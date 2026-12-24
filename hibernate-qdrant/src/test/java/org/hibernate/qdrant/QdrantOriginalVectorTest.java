/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.Session;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.qdrant.internal.QdrantNativeQueryInterpreter;
import org.hibernate.qdrant.jdbc.QdrantGet;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests that the original data of a vector that uses the cosine metric is retained in a payload entry,
 * see {@link QdrantSettings#RETAIN_ORIGINAL_VECTORS}.
 */
@DomainModel(annotatedClasses = QdrantOriginalVectorTest.Item.class)
@SessionFactory
@ServiceRegistry(
		settings = {
				@Setting(name = QdrantSettings.RETAIN_ORIGINAL_VECTORS, value = "true"),
				@Setting(name = AvailableSettings.NATIVE_IGNORE_JDBC_PARAMETERS, value = "true")
		},
		services = {
				@ServiceRegistry.Service(role = NativeQueryInterpreter.class, impl = QdrantNativeQueryInterpreter.class)
		}
)
@RequiresDialect(value = QdrantDialect.class)
public class QdrantOriginalVectorTest {

	private static final float[] V1 = new float[] { 1, 2, 3 };
	private static final float[] V2 = new float[] { 4, 5, 6 };
	private static final float[] V3 = new float[] { -1, 0, 2 };

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new Item( 1L, "first", V1, V1 ) );
			em.persist( new Item( 2L, "second", V2, V2 ) );
			em.persist( new Item( 3L, "third", null, null ) );
		} );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testRead(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Item item = em.find( Item.class, 2L );
			// The vector that uses the cosine metric is read from the payload entry that contains the original data
			assertArrayEquals( V2, item.embedding );
			assertArrayEquals( V2, item.euclidean );
			assertArrayEquals( V1, em.createSelectionQuery( "select i.embedding from Item i where i.id = 1", float[].class )
					.getSingleResult() );
			assertNull( em.find( Item.class, 3L ).embedding );
		} );
	}

	@Test
	public void testStorage(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The original data is a payload entry of the points that have the vector, with the name of the vector
			assertEquals( List.of( "first", "second" ), matching( em, HAS_ORIGINAL_EMBEDDING ) );
			assertEquals( List.of( "first", "second" ), matching( em, "{\"has_vector\":\"embedding\"}" ) );
			assertEquals( List.of( "second" ), matching( em, "{\"key\":\"embedding\",\"range\":{\"gte\":6,\"lte\":6}}" ) );
			// There is no such payload entry for a vector that uses another metric
			assertEquals( List.of(), matching( em, "{\"must_not\":[{\"is_empty\":{\"key\":\"euclidean\"}}]}" ) );
		} );
	}

	@Test
	public void testSearch(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The search uses the vector, and the selected vectors are the original ones
			final List<Item> items = em.createSelectionQuery(
					"from Item i order by cosine_distance(i.embedding, :vec)", Item.class )
					.setParameter( "vec", new float[] { 1, 1, 1 } ).getResultList();
			assertEquals( List.of( "second", "first" ), items.stream().map( item -> item.name ).toList() );
			assertArrayEquals( V2, items.get( 0 ).embedding );
			assertArrayEquals( V1, items.get( 1 ).embedding );
			assertEquals( List.of( "third" ), em.createSelectionQuery(
					"select i.name from Item i where i.embedding is null", String.class ).getResultList() );
		} );
	}

	@Test
	public void testUpdate(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.find( Item.class, 1L ).embedding = V3;
			em.find( Item.class, 3L ).embedding = V1;
		} );
		scope.inTransaction( em -> {
			assertArrayEquals( V3, em.find( Item.class, 1L ).embedding );
			assertArrayEquals( V1, em.find( Item.class, 3L ).embedding );
			assertEquals( 2, em.createMutationQuery( "update Item i set i.embedding = :vec where i.name <> 'second'" )
					.setParameter( "vec", V2 ).executeUpdate() );
			assertEquals( 1, em.createMutationQuery( "update Item i set i.embedding = null where i.id = 2" ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			assertArrayEquals( V2, em.find( Item.class, 1L ).embedding );
			assertArrayEquals( V2, em.find( Item.class, 3L ).embedding );
			// Removing the vector also removes the original data
			assertNull( em.find( Item.class, 2L ).embedding );
			assertEquals( List.of( "first", "third" ), matching( em, HAS_ORIGINAL_EMBEDDING ) );
			assertEquals( List.of( "first", "third" ), matching( em, "{\"has_vector\":\"embedding\"}" ) );
		} );
	}

	@Test
	public void testUpsert(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			session.upsert( new Item( 1L, "first", V3, V3 ) );
			session.upsert( new Item( 4L, "fourth", V2, null ) );
		} );
		scope.inTransaction( em -> {
			assertArrayEquals( V3, em.find( Item.class, 1L ).embedding );
			assertArrayEquals( V2, em.find( Item.class, 4L ).embedding );
		} );
	}

	private static final String HAS_ORIGINAL_EMBEDDING =
			"{\"must_not\":[{\"is_empty\":{\"key\":\"embedding\"}}]}";

	/**
	 * The names of the items that the given Qdrant filter matches.
	 */
	private static List<String> matching(Session session, String filter) {
		final QdrantGet query = new QdrantGet( "Item" );
		query.addField( "name" );
		query.setWhere( filter );
		return session.createNativeQuery( QdrantJsonHelper.serializeDefinition( query ), String.class ).getResultList();
	}

	@Entity(name = "Item")
	@Table(name = "Item", indexes = @Index(name = "item_euclidean", columnList = "euclidean", options = "metric=l2"))
	public static class Item {

		@Id
		Long id;
		String name;
		// Uses the cosine metric by default
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] euclidean;

		public Item() {
		}

		public Item(Long id, String name, float[] embedding, float[] euclidean) {
			this.id = id;
			this.name = name;
			this.embedding = embedding;
			this.euclidean = euclidean;
		}
	}
}
