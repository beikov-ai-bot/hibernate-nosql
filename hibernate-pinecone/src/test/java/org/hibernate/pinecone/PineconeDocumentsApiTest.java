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
import org.hibernate.pinecone.jdbc.PineconeDelete;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.internal.FakePineconeServer;
import org.hibernate.pinecone.jdbc.internal.PineconeDriver;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the Documents API of Pinecone against {@link FakePineconeServer}, since there is no emulator for it.
 * This covers the requests that the driver sends and how it handles the responses,
 * but not how Pinecone itself behaves.
 */
public class PineconeDocumentsApiTest {

	private static final float[] V1 = new float[] { 1, 2, 3 };
	private static final float[] V2 = new float[] { 4, 5, 6 };
	private static final float[] V3 = new float[] { -1, 0, 2 };
	private static final float[] QUERY = new float[] { 1, 1, 1 };

	private FakePineconeServer server;
	private StandardServiceRegistry registry;
	private SessionFactory sessionFactory;

	@BeforeEach
	public void setUp() throws IOException {
		server = new FakePineconeServer();
		registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, PineconeDialect.class.getName() )
				.applySetting( AvailableSettings.JAKARTA_JDBC_DRIVER, PineconeDriver.class.getName() )
				// The Documents API is the default
				.applySetting( AvailableSettings.JAKARTA_JDBC_URL, "jdbc:pinecone://" + server.host() + "?secure=false&indexCache=false" )
				.applySetting( AvailableSettings.JAKARTA_JDBC_USER, "" )
				.applySetting( AvailableSettings.JAKARTA_JDBC_PASSWORD, "key" )
				.applySetting( AvailableSettings.DRIVER, PineconeDriver.class.getName() )
				.applySetting( AvailableSettings.URL, "jdbc:pinecone://" + server.host() + "?secure=false&indexCache=false" )
				.applySetting( AvailableSettings.USER, "" )
				.applySetting( AvailableSettings.PASS, "key" )
				.applySetting( "hibernate.connection.init_sql", "" )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "create-drop" )
				.build();
		sessionFactory = new MetadataSources( registry )
				.addAnnotatedClass( Article.class )
				.buildMetadata()
				.buildSessionFactory();
		sessionFactory.inTransaction( em -> {
			em.persist( new Article( 1L, "Hibernate", 5, true, new String[] { "java", "orm" }, new Integer[] { 2001, 2024 },
					Instant.parse( "2001-05-23T10:15:30.123Z" ), "Hibernate is an object relational mapper for Java", V1 ) );
			em.persist( new Article( 2L, "Pinecone", 3, true, new String[] { "vector", "search" }, new Integer[] { 2019 },
					Instant.parse( "2019-01-01T00:00:00Z" ), "Pinecone is a vector database", V2 ) );
			em.persist( new Article( 3L, "Draft", null, false, new String[] { "java" }, null, null, null, V3 ) );
		} );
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
		final FakePineconeServer.Request request = server.requests().stream()
				.filter( r -> r.method().equals( "POST" ) && r.path().equals( "/indexes" ) )
				.findFirst().orElseThrow();
		assertEquals( "2026-10", request.apiVersion() );
		assertEquals(
				json( """
						{
							"name": "article",
							"deployment": { "deployment_type": "managed", "cloud": "aws", "region": "us-east-1" },
							"schema": { "fields": {
								"content_vector": { "type": "dense_vector", "dimension": 3, "metric": "cosine" },
								"content": { "type": "string", "full_text_search": {} }
							} }
						}
						""" ),
				request.body()
		);
		sessionFactory.close();
		sessionFactory = null;
		assertTrue( server.requests().stream()
				.anyMatch( r -> r.method().equals( "DELETE" ) && r.path().equals( "/indexes/article" ) ) );
	}

	@Test
	public void testStoredDocument() {
		assertEquals(
				json( """
						{
							"_id": "1",
							"title": "Hibernate",
							"rating": 5,
							"published": true,
							"tags": ["java", "orm"],
							"years": ["2001", "2024"],
							"created": 990612930123,
							"content": "Hibernate is an object relational mapper for Java",
							"content_vector": [1.0, 2.0, 3.0]
						}
						""" ),
				server.document( "article", "1" )
		);
		// A null value is not stored
		assertEquals(
				json( """
						{ "_id": "3", "title": "Draft", "published": false, "tags": ["java"], "content_vector": [-1.0, 0.0, 2.0] }
						""" ),
				server.document( "article", "3" )
		);
		assertEquals( "/index/article/namespaces/__default__/documents/upsert", server.lastRequest( "/upsert" ).path() );
	}

	@Test
	public void testFind() {
		sessionFactory.inTransaction( em -> {
			final Article article = em.find( Article.class, 1L );
			assertEquals( "Hibernate", article.title );
			assertEquals( 5, article.rating );
			assertArrayEquals( new String[] { "java", "orm" }, article.tags );
			assertArrayEquals( new Integer[] { 2001, 2024 }, article.years );
			assertEquals( Instant.parse( "2001-05-23T10:15:30.123Z" ), article.created );
			assertEquals( "Hibernate is an object relational mapper for Java", article.document );
			assertArrayEquals( V1, article.embedding );
			assertEquals( json( "{\"ids\":[\"1\"]}" ), server.lastRequest( "/fetch" ).body() );
			final Article draft = em.find( Article.class, 3L );
			assertNull( draft.rating );
			assertNull( draft.years );
			assertNull( draft.created );
			assertNull( draft.document );
			assertNull( em.find( Article.class, 4L ) );
		} );
	}

	@Test
	public void testFilters() {
		assertEquals( List.of( "Hibernate", "Pinecone" ), titles( "from Article a where a.rating >= 3" ) );
		// The Documents API can select by filter without a vector search
		assertEquals( json( "{\"rating\":{\"$gte\":3}}" ), server.lastRequest( "/fetch" ).body().get( "filter" ) );
		assertEquals( List.of( "Draft" ), titles( "from Article a where a.rating is null" ) );
		assertEquals( List.of( "Pinecone" ), titles( "from Article a where a.rating <> 5" ) );
		assertEquals( List.of( "Hibernate" ), titles( "from Article a where not (a.rating <= 3)" ) );
		assertEquals( List.of( "Draft", "Hibernate" ), titles( "from Article a where array_contains(a.tags, 'java')" ) );
		assertEquals( List.of( "Hibernate" ), titles( "from Article a where array_contains(a.years, 2024)" ) );
		assertEquals( List.of( "Pinecone" ), titles( "from Article a where a.created > {ts '2010-01-01 00:00:00'}" ) );
		assertEquals( List.of( "Draft", "Pinecone" ), titles( "from Article a where a.id in (2, 3)" ) );
		assertEquals( List.of( "Pinecone" ), titles( "from Article a where a.id in (2, 3) and a.published" ) );
		assertEquals( List.of( "Draft", "Hibernate", "Pinecone" ), titles( "from Article a" ) );
		sessionFactory.inTransaction( em -> {
			assertEquals( 3L, em.createSelectionQuery( "select count(*) from Article a", Long.class ).getSingleResult() );
			assertEquals( 2L, em.createSelectionQuery( "select count(*) from Article a where a.published", Long.class )
					.getSingleResult() );
		} );
	}

	@Test
	public void testVectorSearch() {
		sessionFactory.inTransaction( em -> {
			final List<Tuple> results = em.createSelectionQuery(
					"select a.title, cosine_distance(a.embedding, :vec) from Article a where a.published "
							+ "order by cosine_distance(a.embedding, :vec)", Tuple.class )
					.setParameter( "vec", QUERY ).setMaxResults( 2 ).getResultList();
			assertEquals( List.of( "Pinecone", "Hibernate" ), results.stream().map( tuple -> tuple.get( 0 ) ).toList() );
			assertEquals( 1 - 15 / Math.sqrt( 3 * 77 ), results.get( 0 ).get( 1, Double.class ), 0.00001D );
			final JsonObject body = server.lastRequest( "/search" ).body();
			assertEquals(
					json( "{\"type\":\"dense_vector\",\"field\":\"content_vector\",\"values\":[1.0,1.0,1.0]}" ),
					body.getAsJsonArray( "score_by" ).get( 0 )
			);
			assertEquals( 2, body.get( "top_k" ).getAsInt() );
			assertEquals( json( "{\"published\":{\"$eq\":true}}" ), body.get( "filter" ) );

			final List<Article> articles = em.createSelectionQuery(
					"from Article a where cosine_distance(a.embedding, :vec) < 0.5 order by cosine_distance(a.embedding, :vec)",
					Article.class ).setParameter( "vec", QUERY ).getResultList();
			assertEquals( List.of( "Pinecone", "Hibernate" ), articles.stream().map( article -> article.title ).toList() );
			assertArrayEquals( V2, articles.get( 0 ).embedding );
			assertEquals( "Pinecone is a vector database", articles.get( 0 ).document );
		} );
	}

	@Test
	public void testUpdate() {
		// An update of an entity removes the fields that are set to null
		sessionFactory.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			article.rating = null;
			article.title = "Pinecone DB";
			article.document = "Updated";
		} );
		final JsonObject document = server.document( "article", "2" );
		assertFalse( document.has( "rating" ) );
		assertEquals( "Pinecone DB", document.get( "title" ).getAsString() );
		assertEquals( "Updated", document.get( "content" ).getAsString() );
		assertTrue( server.lastRequest( "/update" ).body().has( "documents" ) );

		sessionFactory.inTransaction( em -> {
			// An update of metadata by filter is a single request
			assertEquals( 2, em.createMutationQuery( "update Article a set a.rating = 4, a.title = null where a.published" )
					.executeUpdate() );
			assertEquals(
					json( """
							{ "filter": { "published": { "$eq": true } }, "set_fields": { "rating": 4 }, "remove_fields": ["title"] }
							""" ),
					server.lastRequest( "/update" ).body()
			);
			assertEquals( 0, em.createMutationQuery( "update Article a set a.rating = 1 where a.rating > 4" ).executeUpdate() );
			// A field of the schema can only be updated by id
			assertEquals( 1, em.createMutationQuery( "update Article a set a.document = 'Empty' where not a.published" )
					.executeUpdate() );
			assertEquals(
					json( "{\"documents\":[{\"_id\":\"3\",\"content\":\"Empty\"}]}" ),
					server.lastRequest( "/update" ).body()
			);
			assertEquals( 1, em.createMutationQuery( "update Article a set a.embedding = :vec where a.id = 1" )
					.setParameter( "vec", V3 ).executeUpdate() );
			// A document that does not exist is not updated
			assertEquals( 0, em.createMutationQuery( "update Article a set a.rating = 1 where a.id = 4" ).executeUpdate() );
		} );
		assertEquals( 4, server.document( "article", "1" ).get( "rating" ).getAsInt() );
		assertFalse( server.document( "article", "1" ).has( "title" ) );
		assertEquals( "Empty", server.document( "article", "3" ).get( "content" ).getAsString() );
		assertEquals( json( "{\"v\":[-1.0,0.0,2.0]}" ).get( "v" ), server.document( "article", "1" ).get( "content_vector" ) );
		assertNull( server.document( "article", "4" ) );
	}

	/**
	 * With <code>deleteByFilter=emulated</code>, the documents to delete are selected first and then deleted by id.
	 */
	@Test
	public void testEmulatedDeleteByFilter() throws SQLException {
		final PineconeDelete delete = new PineconeDelete( "article" );
		delete.setWhere( "{\"published\":{\"$eq\":false}}" );
		final String url = "jdbc:pinecone://" + server.host() + "?secure=false&deleteByFilter=emulated";
		try ( Connection connection = new PineconeDriver().connect( url, new Properties() );
				Statement statement = connection.createStatement() ) {
			assertEquals( 1, statement.executeUpdate( PineconeJsonHelper.serializeDefinition( delete ) ) );
		}
		assertEquals( json( "{\"ids\":[\"3\"]}" ), server.lastRequest( "/delete" ).body() );
		assertNull( server.document( "article", "3" ) );
	}

	@Test
	public void testDelete() {
		sessionFactory.inTransaction( em -> {
			// A delete by filter is a single request
			assertEquals( 1, em.createMutationQuery( "delete from Article a where not a.published" ).executeUpdate() );
			assertEquals( json( "{\"filter\":{\"published\":{\"$eq\":false}}}" ), server.lastRequest( "/delete" ).body() );
			assertEquals( 0, em.createMutationQuery( "delete from Article a where a.id = 3" ).executeUpdate() );
			em.remove( em.find( Article.class, 1L ) );
		} );
		assertNull( server.document( "article", "1" ) );
		assertNull( server.document( "article", "3" ) );
		assertEquals( json( "{\"ids\":[\"1\"]}" ), server.lastRequest( "/delete" ).body() );
		sessionFactory.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery( "delete from Article a" ).executeUpdate() );
			assertEquals( json( "{\"delete_all\":true}" ), server.lastRequest( "/delete" ).body() );
			assertEquals( 0L, em.createSelectionQuery( "select count(*) from Article a", Long.class ).getSingleResult() );
		} );
	}

	/**
	 * A long text column is a text field of the schema, which is not limited by the size of the metadata.
	 */
	@Test
	public void testLongText() {
		final String text = "Lorem ipsum dolor sit amet. ".repeat( 3000 );
		sessionFactory.inTransaction( em -> em.find( Article.class, 3L ).document = text );
		sessionFactory.inTransaction( em -> assertEquals( text, em.find( Article.class, 3L ).document ) );
		// Pinecone limits a text field to 100 KB
		assertThrows( Exception.class, () -> sessionFactory.inTransaction(
				em -> em.find( Article.class, 3L ).document = "x".repeat( 100_001 ) ) );
	}

	/**
	 * The text-match operators filter by the words of a long text column, for a fetch as well as for a search.
	 */
	@Test
	public void testTextMatch() {
		assertEquals( List.of( "Hibernate" ), titles( "from Article a where match_phrase(a.document, 'relational mapper')" ) );
		assertEquals(
				json( "{\"content\":{\"$match_phrase\":\"relational mapper\"}}" ),
				server.lastRequest( "/fetch" ).body().get( "filter" )
		);
		assertEquals( List.of(), titles( "from Article a where match_phrase(a.document, 'mapper relational')" ) );
		assertEquals( List.of( "Hibernate" ), titles( "from Article a where match_all(a.document, 'mapper relational')" ) );
		assertEquals( List.of(), titles( "from Article a where match_all(a.document, 'vector mapper')" ) );
		assertEquals( List.of( "Hibernate", "Pinecone" ), titles( "from Article a where match_any(a.document, 'vector mapper')" ) );
		assertEquals(
				List.of( "Pinecone" ),
				titles( "from Article a where match_any(a.document, 'vector mapper') and a.rating < 5" )
		);
		sessionFactory.inTransaction( em -> {
			assertEquals( 1L, em.createSelectionQuery(
					"select count(*) from Article a where match_any(a.document, :query)", Long.class )
					.setParameter( "query", "DATABASE" ).getSingleResult() );
			// A document without the text does not match, so the negation finds it
			assertEquals( List.of( "Draft", "Hibernate" ), em.createSelectionQuery(
					"select a.title from Article a where not match_any(a.document, 'vector') order by cosine_distance(a.embedding, :vec)",
					String.class ).setParameter( "vec", V3 ).setMaxResults( 5 ).getResultList() );
			assertEquals(
					json( "{\"$not\":{\"content\":{\"$match_any\":\"vector\"}}}" ),
					server.lastRequest( "/search" ).body().get( "filter" )
			);
		} );
	}

	/**
	 * Pinecone rejects a text-match operator in the filter of an update or delete, so the documents are selected first.
	 */
	@Test
	public void testTextMatchMutation() {
		sessionFactory.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery(
					"update Article a set a.rating = 1 where match_all(a.document, 'vector database')" ).executeUpdate() );
			assertEquals( json( "{\"documents\":[{\"_id\":\"2\",\"rating\":1}]}" ), server.lastRequest( "/update" ).body() );
			assertEquals( 1, em.createMutationQuery(
					"delete from Article a where match_any(a.document, 'java')" ).executeUpdate() );
			assertEquals( json( "{\"ids\":[\"1\"]}" ), server.lastRequest( "/delete" ).body() );
		} );
		assertEquals( List.of( "Draft", "Pinecone" ), titles( "from Article a" ) );
	}

	/**
	 * Many documents are stored and read with multiple requests.
	 */
	@Test
	public void testBatches() {
		final String text = "x".repeat( 2000 );
		sessionFactory.inStatelessTransaction( em -> {
			for ( long id = 10; id < 2510; id++ ) {
				em.insert( new Article( id, "Batch", 1, true, null, null, null, text, V1 ) );
			}
		} );
		sessionFactory.inTransaction( em -> {
			assertEquals( 2500, em.createSelectionQuery( "from Article a where a.title = 'Batch'", Article.class )
					.getResultList().size() );
			assertEquals( 2503, em.createSelectionQuery( "from Article a", Article.class ).getResultList().size() );
			assertEquals( 2500, em.createMutationQuery( "update Article a set a.document = 'y' where a.title = 'Batch'" )
					.executeUpdate() );
			assertEquals( 2500, em.createMutationQuery( "delete from Article a where a.title = 'Batch'" ).executeUpdate() );
		} );
	}

	private List<String> titles(String hql) {
		return sessionFactory.fromSession( em -> em.createSelectionQuery( hql, Article.class ).getResultList() )
				.stream().map( article -> article.title ).sorted().toList();
	}

	@Entity(name = "Article")
	@Table(name = "article")
	public static class Article {

		@Id
		Long id;
		String title;
		Integer rating;
		boolean published;
		String[] tags;
		Integer[] years;
		Instant created;
		@Column(name = "content")
		@JdbcTypeCode(SqlTypes.LONG32VARCHAR)
		String document;
		@Column(name = "content_vector", nullable = false)
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;

		public Article() {
		}

		public Article(
				Long id,
				String title,
				Integer rating,
				boolean published,
				String[] tags,
				Integer[] years,
				Instant created,
				String document,
				float[] embedding) {
			this.id = id;
			this.title = title;
			this.rating = rating;
			this.published = published;
			this.tags = tags;
			this.years = years;
			this.created = created;
			this.document = document;
			this.embedding = embedding;
		}
	}
}
