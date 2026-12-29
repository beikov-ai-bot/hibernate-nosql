/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.pinecone.jdbc.PineconeCreateIndex;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.internal.FakePineconeServer;
import org.hibernate.pinecone.jdbc.internal.PineconeDriver;
import org.hibernate.type.SqlTypes;
import org.hibernate.vector.SparseFloatVector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests sparse vectors, which the driver only supports with the Documents API of Pinecone,
 * against {@link FakePineconeServer}.
 */
public class PineconeSparseVectorTest {

	private static final float[] DENSE = new float[] { 1, 2, 3 };
	private static final float[] S1 = new float[] { 0, 2, 3, 0 };
	private static final float[] S2 = new float[] { 0, 5, 6, 0 };
	private static final float[] S3 = new float[] { 7, 0, 0, 0 };
	private static final float[] QUERY = new float[] { 1, 1, 1, 0 };

	private FakePineconeServer server;
	private StandardServiceRegistry registry;
	private SessionFactory sessionFactory;

	@BeforeEach
	public void setUp() throws IOException {
		server = new FakePineconeServer();
		sessionFactory = buildSessionFactory( "", HybridEntity.class, SparseEntity.class );
		sessionFactory.inTransaction( em -> {
			em.persist( new HybridEntity( 1L, "one", DENSE, new SparseFloatVector( S1 ) ) );
			em.persist( new HybridEntity( 2L, "two", DENSE, new SparseFloatVector( S2 ) ) );
			em.persist( new HybridEntity( 3L, "three", DENSE, null ) );
			em.persist( new SparseEntity( 1L, new SparseFloatVector( S1 ) ) );
			em.persist( new SparseEntity( 2L, new SparseFloatVector( S3 ) ) );
		} );
	}

	private SessionFactory buildSessionFactory(String urlParameters, Class<?>... entityClasses) {
		final String url = "jdbc:pinecone://" + server.host() + "?secure=false&indexCache=false" + urlParameters;
		registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, PineconeDialect.class.getName() )
				.applySetting( AvailableSettings.JAKARTA_JDBC_DRIVER, PineconeDriver.class.getName() )
				.applySetting( AvailableSettings.JAKARTA_JDBC_URL, url )
				.applySetting( AvailableSettings.JAKARTA_JDBC_USER, "" )
				.applySetting( AvailableSettings.JAKARTA_JDBC_PASSWORD, "key" )
				.applySetting( AvailableSettings.DRIVER, PineconeDriver.class.getName() )
				.applySetting( AvailableSettings.URL, url )
				.applySetting( AvailableSettings.USER, "" )
				.applySetting( AvailableSettings.PASS, "key" )
				.applySetting( "hibernate.connection.init_sql", "" )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" )
				.build();
		return new MetadataSources( registry ).addAnnotatedClasses( entityClasses ).buildMetadata().buildSessionFactory();
	}

	@AfterEach
	public void tearDown() {
		if ( sessionFactory != null ) {
			sessionFactory.close();
		}
		if ( registry != null ) {
			registry.close();
		}
		server.close();
	}

	private static JsonObject json(String json) {
		return JsonParser.parseString( json ).getAsJsonObject();
	}

	@Test
	public void testSchemaGeneration() {
		final List<JsonObject> schemas = server.requests().stream()
				.filter( r -> r.method().equals( "POST" ) && r.path().equals( "/indexes" ) )
				.map( r -> r.body().getAsJsonObject( "schema" ).getAsJsonObject( "fields" ) )
				.toList();
		assertTrue( schemas.contains( json( """
				{
					"embedding": { "type": "dense_vector", "dimension": 3, "metric": "cosine" },
					"keywords": { "type": "sparse_vector" }
				}
				""" ) ), schemas.toString() );
		// An index need not have a dense vector
		assertTrue( schemas.contains( json( "{\"keywords\":{\"type\":\"sparse_vector\"}}" ) ), schemas.toString() );
	}

	@Test
	public void testStoredDocument() {
		// Only the dimensions that have a value are stored
		assertEquals(
				json( """
						{
							"_id": "1",
							"title": "one",
							"embedding": [1.0, 2.0, 3.0],
							"keywords": { "indices": [1, 2], "values": [2.0, 3.0] }
						}
						""" ),
				server.document( "hybrid", "1" )
		);
		assertFalse( server.document( "hybrid", "3" ).has( "keywords" ) );
		assertEquals(
				json( "{\"_id\":\"2\",\"keywords\":{\"indices\":[0],\"values\":[7.0]}}" ),
				server.document( "sparse", "2" )
		);
	}

	@Test
	public void testRead() {
		sessionFactory.inTransaction( em -> {
			final HybridEntity entity = em.find( HybridEntity.class, 1L );
			assertArrayEquals( S1, entity.keywords.toDenseVector() );
			assertArrayEquals( DENSE, entity.embedding );
			assertEquals( null, em.find( HybridEntity.class, 3L ).keywords );
			assertArrayEquals( S3, em.find( SparseEntity.class, 2L ).keywords.toDenseVector() );
			assertEquals( 2, em.createSelectionQuery( "from SparseEntity e", SparseEntity.class ).getResultList().size() );
		} );
	}

	@Test
	public void testInnerProduct() {
		sessionFactory.inTransaction( em -> {
			final List<Tuple> results = em.createSelectionQuery(
					"select e.title, inner_product(e.keywords, :vec) from HybridEntity e order by 2 desc", Tuple.class )
					.setParameter( "vec", new SparseFloatVector( QUERY ) ).getResultList();
			// A document without a sparse vector is not found
			assertEquals( List.of( "two", "one" ), results.stream().map( tuple -> tuple.get( 0 ) ).toList() );
			assertEquals( 11D, results.get( 0 ).get( 1, Double.class ), 0D );
			assertEquals( 5D, results.get( 1 ).get( 1, Double.class ), 0D );
			assertEquals(
					json( """
							{ "type": "sparse_vector", "field": "keywords", "sparse_values": { "indices": [0, 1, 2], "values": [1.0, 1.0, 1.0] } }
							""" ),
					server.lastRequest( "/search" ).body().getAsJsonArray( "score_by" ).get( 0 )
			);

			final List<Tuple> negative = em.createSelectionQuery(
					"select e.id, negative_inner_product(e.keywords, :vec) from SparseEntity e "
							+ "where negative_inner_product(e.keywords, :vec) < -1 order by 2", Tuple.class )
					.setParameter( "vec", new SparseFloatVector( QUERY ) ).setMaxResults( 5 ).getResultList();
			assertEquals( List.of( 2L, 1L ), negative.stream().map( tuple -> tuple.get( 0 ) ).toList() );
			assertEquals( -7D, negative.get( 0 ).get( 1, Double.class ), 0D );

			// The dense vector of the same entity is searched with its own metric
			assertEquals( 3, em.createSelectionQuery(
					"from HybridEntity e where e.title is not null order by cosine_distance(e.embedding, :vec)", HybridEntity.class )
					.setParameter( "vec", DENSE ).getResultList().size() );
		} );
	}

	@Test
	public void testUnsupportedDistanceFunction() {
		sessionFactory.inTransaction( em -> {
			final Exception exception = assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from HybridEntity e order by cosine_distance(e.keywords, :vec)", HybridEntity.class )
					.setParameter( "vec", new SparseFloatVector( QUERY ) ).getResultList() );
			assertTrue( rootCause( exception ).getMessage().contains( "only supports the inner product for sparse vectors" ),
					exception.toString() );
		} );
	}

	@Test
	public void testUpdate() {
		sessionFactory.inTransaction( em -> {
			em.find( HybridEntity.class, 1L ).keywords = new SparseFloatVector( S3 );
			em.find( HybridEntity.class, 2L ).keywords = null;
		} );
		assertEquals( json( "{\"indices\":[0],\"values\":[7.0]}" ), server.document( "hybrid", "1" ).get( "keywords" ) );
		assertFalse( server.document( "hybrid", "2" ).has( "keywords" ) );
		sessionFactory.inTransaction( em -> assertEquals( 2, em.createMutationQuery(
				"update HybridEntity e set e.keywords = :vec where e.title <> 'one'" )
				.setParameter( "vec", new SparseFloatVector( S1 ) ).executeUpdate() ) );
		assertEquals( json( "{\"indices\":[1,2],\"values\":[2.0,3.0]}" ), server.document( "hybrid", "3" ).get( "keywords" ) );
	}

	/**
	 * The driver only supports sparse vectors with the Documents API.
	 */
	@Test
	public void testVectorsApi() throws SQLException {
		final String url = "jdbc:pinecone://" + server.host() + "?secure=false&api=vectors&apiVersion=2026-10";
		final PineconeCreateIndex create = new PineconeCreateIndex( "legacysparse" );
		create.setSparseField( "keywords" );
		try ( Connection connection = new PineconeDriver().connect( url, new Properties() );
				Statement statement = connection.createStatement() ) {
			final String message = assertThrows(
					SQLFeatureNotSupportedException.class,
					() -> statement.executeUpdate( PineconeJsonHelper.serializeDefinition( create ) )
			).getMessage();
			assertTrue( message.contains( "only supports sparse vectors with the Documents API" ), message );
		}
	}

	private static Throwable rootCause(Throwable throwable) {
		while ( throwable.getCause() != null && throwable.getCause() != throwable ) {
			throwable = throwable.getCause();
		}
		return throwable;
	}

	@Entity(name = "HybridEntity")
	@Table(name = "hybrid")
	public static class HybridEntity {
		@Id
		Long id;
		String title;
		@Column(nullable = false)
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
		@JdbcTypeCode(SqlTypes.SPARSE_VECTOR_FLOAT32)
		@Array(length = 4)
		SparseFloatVector keywords;

		public HybridEntity() {
		}

		public HybridEntity(Long id, String title, float[] embedding, SparseFloatVector keywords) {
			this.id = id;
			this.title = title;
			this.embedding = embedding;
			this.keywords = keywords;
		}
	}

	@Entity(name = "SparseEntity")
	@Table(name = "sparse")
	public static class SparseEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.SPARSE_VECTOR_FLOAT32)
		@Array(length = 4)
		SparseFloatVector keywords;

		public SparseEntity() {
		}

		public SparseEntity(Long id, SparseFloatVector keywords) {
			this.id = id;
			this.keywords = keywords;
		}
	}
}
