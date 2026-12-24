/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests the <code>forceInsertBatch</code> property of the driver, which is passed as connection property here.
 */
@DomainModel(annotatedClasses = WeaviateForceInsertBatchTest.Item.class)
@SessionFactory
@ServiceRegistry(settings = @Setting(name = "hibernate.connection.forceInsertBatch", value = "true"))
@RequiresDialect(value = WeaviateDialect.class)
public class WeaviateForceInsertBatchTest {

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testBatchWithAssignedIds(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> session.insert( new Item( 1L, "Original", "description" ) ) );
		// The objects of a JDBC batch are created with a single request, which replaces an object that exists
		scope.inStatelessTransaction( session -> {
			session.setJdbcBatchSize( 10 );
			session.insertMultiple( List.of( new Item( 1L, "Replaced", null ), new Item( 2L, "New", null ) ) );
		} );
		scope.inTransaction( em -> {
			final Item item = em.find( Item.class, 1L );
			assertEquals( "Replaced", item.name );
			assertNull( item.description );
			assertEquals( "New", em.find( Item.class, 2L ).name );
		} );
	}

	@Test
	public void testSingleInsert(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> session.insert( new Item( 1L, "Original", null ) ) );
		// A single object is still created on its own, which fails if the id exists
		assertThrows( Exception.class, () -> scope.inStatelessTransaction(
				session -> session.insert( new Item( 1L, "Duplicate", null ) ) ) );
		scope.inTransaction( em -> assertEquals( "Original", em.find( Item.class, 1L ).name ) );
	}

	@Test
	public void testInsertIgnoringExisting(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> session.insert( new Item( 1L, "Original", null ) ) );
		// Ignoring an object that exists is not possible with a batch request
		scope.inTransaction( em -> assertEquals( 1, em.createMutationQuery(
				"insert into Item(id, name) values (1, 'Ignored'), (2, 'New') on conflict do nothing" ).executeUpdate() ) );
		scope.inTransaction( em -> {
			assertEquals( "Original", em.find( Item.class, 1L ).name );
			assertEquals( "New", em.find( Item.class, 2L ).name );
		} );
	}

	@Entity(name = "Item")
	@Table(name = "Item")
	public static class Item {

		@Id
		Long id;
		String name;
		String description;

		public Item() {
		}

		public Item(Long id, String name, String description) {
			this.id = id;
			this.name = name;
			this.description = description;
		}
	}
}
