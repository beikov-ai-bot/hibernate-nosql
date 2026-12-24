/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Environment;
import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.qdrant.internal.QdrantNativeQueryInterpreter;
import org.hibernate.qdrant.jdbc.QdrantGet;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.tool.schema.Action;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests that an empty array can be told from null, which the driver achieves by storing it as empty object,
 * unless that is disabled through the <code>emptyArrayAsObject</code> parameter of the JDBC URL.
 */
@RequiresDialect(value = QdrantDialect.class)
public class QdrantEmptyArrayTest {

	private static final String IS_EMPTY = "{\"is_empty\":{\"key\":\"tags\"}}";

	@Test
	public void testEmptyArrayAsObject() {
		// Enabled by default
		inSessionFactory( null, sessionFactory -> {
			sessionFactory.inTransaction( em -> {
				assertEquals( List.of( 3L ), ids( em, "tags is null" ) );
				assertEquals( List.of( 1L, 2L ), ids( em, "tags is not null" ) );
				assertEquals( List.of( 3L ), ids( em, "numbers is null" ) );
				assertEquals( List.of( 1L, 2L ), ids( em, "numbers is not null" ) );
				// Only the absent entry is empty for Qdrant
				assertEquals( List.of( 3L ), matching( em, IS_EMPTY ) );
				// The empty object is not an element of the array
				assertEquals( List.of( 1L ), ids( em, "array_contains(tags, 'a')" ) );
				assertEquals( List.of(), ids( em, "array_contains(tags, '')" ) );
				assertEquals( List.of( 1L ), ids( em, "array_contains(numbers, 1L)" ) );
				assertRead( em );

				// Updating to and from an empty array, through the entity and through a query
				em.find( Sample.class, 1L ).tags = new String[0];
				em.find( Sample.class, 2L ).tags = new String[] { "b" };
			} );
			sessionFactory.inTransaction( em -> {
				assertEquals( 1, em.createMutationQuery( "update Sample s set s.tags = :tags, s.numbers = :numbers where s.id = 3" )
						.setParameter( "tags", new String[0] ).setParameter( "numbers", new Long[0] ).executeUpdate() );
			} );
			sessionFactory.inTransaction( em -> {
				assertEquals( List.of(), ids( em, "tags is null" ) );
				assertEquals( List.of( 1L, 2L, 3L ), ids( em, "tags is not null" ) );
				assertEquals( List.of( 1L, 2L, 3L ), ids( em, "numbers is not null" ) );
				assertArrayEquals( new String[0], em.find( Sample.class, 1L ).tags );
				assertArrayEquals( new String[] { "b" }, em.find( Sample.class, 2L ).tags );
				assertArrayEquals( new String[0], em.find( Sample.class, 3L ).tags );
				assertArrayEquals( new Long[0], em.find( Sample.class, 3L ).numbers );
				em.find( Sample.class, 1L ).tags = null;
			} );
			sessionFactory.inTransaction( em -> assertEquals( List.of( 1L ), ids( em, "tags is null" ) ) );
		} );
	}

	@Test
	public void testDisabled() {
		inSessionFactory( "emptyArrayAsObject=false", sessionFactory -> sessionFactory.inTransaction( em -> {
			// The empty array is stored as it is, which Qdrant can't tell from an absent entry
			assertEquals( List.of( 2L, 3L ), matching( em, IS_EMPTY ) );
			assertEquals( List.of( 2L, 3L ), ids( em, "tags is null" ) );
			assertEquals( List.of( 1L ), ids( em, "tags is not null" ) );
			assertRead( em );
		} ) );
	}

	private static void assertRead(Session em) {
		assertArrayEquals( new String[] { "a" }, em.find( Sample.class, 1L ).tags );
		assertArrayEquals( new String[0], em.find( Sample.class, 2L ).tags );
		assertArrayEquals( new Long[0], em.find( Sample.class, 2L ).numbers );
		assertNull( em.find( Sample.class, 3L ).tags );
		assertNull( em.find( Sample.class, 3L ).numbers );
	}

	private static List<Long> ids(Session em, String predicate) {
		return em.createSelectionQuery( "select s.id from Sample s where " + predicate.replaceAll( "\\b(tags|numbers)\\b", "s.$1" ),
				Long.class ).getResultList().stream().sorted().toList();
	}

	/**
	 * The ids of the samples that the given Qdrant filter matches.
	 */
	private static List<Long> matching(Session em, String filter) {
		final QdrantGet query = new QdrantGet( "Sample" );
		query.addField( QdrantJsonHelper.ID_KEY );
		query.setWhere( filter );
		return em.createNativeQuery( QdrantJsonHelper.serializeDefinition( query ), Long.class ).getResultList()
				.stream().sorted().toList();
	}

	private static void inSessionFactory(String urlParameter, Consumer<SessionFactory> action) {
		final StandardServiceRegistryBuilder registryBuilder = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.HBM2DDL_AUTO, Action.CREATE_DROP )
				.applySetting( AvailableSettings.NATIVE_IGNORE_JDBC_PARAMETERS, "true" )
				.addService( NativeQueryInterpreter.class, new QdrantNativeQueryInterpreter() );
		if ( urlParameter != null ) {
			final String url = Environment.getProperties().getProperty( AvailableSettings.URL );
			registryBuilder.applySetting( AvailableSettings.URL, url + ( url.contains( "?" ) ? "&" : "?" ) + urlParameter );
		}
		final StandardServiceRegistry registry = registryBuilder.build();
		try ( SessionFactory sessionFactory = new MetadataSources( registry ).addAnnotatedClass( Sample.class )
				.buildMetadata().buildSessionFactory() ) {
			sessionFactory.inTransaction( em -> {
				em.persist( new Sample( 1L, new String[] { "a" }, new Long[] { 1L } ) );
				em.persist( new Sample( 2L, new String[0], new Long[0] ) );
				em.persist( new Sample( 3L, null, null ) );
			} );
			action.accept( sessionFactory );
		}
		finally {
			StandardServiceRegistryBuilder.destroy( registry );
		}
	}

	@Entity(name = "Sample")
	public static class Sample {

		@Id
		Long id;
		String[] tags;
		Long[] numbers;

		public Sample() {
		}

		public Sample(Long id, String[] tags, Long[] numbers) {
			this.id = id;
			this.tags = tags;
			this.numbers = numbers;
		}
	}
}
