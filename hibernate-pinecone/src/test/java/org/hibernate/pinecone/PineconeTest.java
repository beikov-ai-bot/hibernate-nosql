/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.Session;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.pinecone.internal.PineconeNativeQueryInterpreter;
import org.hibernate.pinecone.jdbc.PineconeDelete;
import org.hibernate.pinecone.jdbc.PineconeGet;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.PineconeNumberValue;
import org.hibernate.pinecone.jdbc.PineconeStringValue;
import org.hibernate.pinecone.jdbc.PineconeUpsert;
import org.hibernate.pinecone.jdbc.internal.PineconeDriver;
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

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the behavior that is specific to Pinecone.
 * The behavior that is common to all stores is covered by the {@code hibernate-basic-tests}
 * and {@code hibernate-vector-tests} modules.
 */
@DomainModel(annotatedClasses = PineconeTest.Article.class)
@SessionFactory
@ServiceRegistry(
		settings = {
				@Setting(name = AvailableSettings.NATIVE_IGNORE_JDBC_PARAMETERS, value = "true")
		},
		services = {
				@ServiceRegistry.Service(role = NativeQueryInterpreter.class, impl = PineconeNativeQueryInterpreter.class)
		}
)
@RequiresDialect(value = PineconeDialect.class)
public class PineconeTest {

	private static final float[] V1 = new float[] { 1, 2, 3 };
	private static final float[] V2 = new float[] { 4, 5, 6 };
	private static final float[] V3 = new float[] { -1, 0, 2 };
	private static final float[] QUERY = new float[] { 1, 1, 1 };

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new Article( 1L, "Hibernate", 5, true, new String[] { "java", "orm" }, new Integer[] { 2001, 2024 },
					"Hibernate is an object relational mapper for Java", V1 ) );
			em.persist( new Article( 2L, "Pinecone", 3, true, new String[] { "vector", "search" }, new Integer[] { 2019 },
					"Pinecone is a vector database", V2 ) );
			em.persist( new Article( 3L, "Draft", null, false, new String[] { "java" }, null, null, V3 ) );
			em.find( Article.class, 1L ).created = Instant.parse( "2001-05-23T10:15:30.123Z" );
			em.find( Article.class, 2L ).created = Instant.parse( "2019-01-01T00:00:00Z" );
			em.find( Article.class, 1L ).releases = new LocalDate[] { LocalDate.of( 2001, 5, 23 ), LocalDate.of( 2024, 12, 2 ) };
		} );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	/**
	 * The text-match operators are only supported by the Documents API.
	 */
	@Test
	public void testTextMatch(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Exception exception = assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where match_any(a.document, 'java')", Article.class ).getResultList() );
			assertTrue(
					rootCause( exception ).getMessage().contains( "The $match_any operator requires the Documents API" ),
					exception.toString()
			);
		} );
	}

	@Test
	public void testDistanceFunctionNotMatchingMetric(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The index of the article table uses the cosine metric
			final Exception exception = assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by euclidean_distance(a.embedding, :vec)", Article.class )
					.setParameter( "vec", QUERY ).getResultList() );
			assertTrue( rootCause( exception ).getMessage().contains( "requires the metric [l2]" ), exception.toString() );
		} );
	}

	@Test
	public void testUnsupportedQueries(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Pinecone can only order by the distance of a vector search
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by a.title", Article.class ).getResultList() );
			// Pinecone has no pattern matching
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.title like '%bern%'", Article.class ).getResultList() );
			// Pinecone can only filter by id through a list of ids
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.id > 1", Article.class ).getResultList() );
		} );
	}

	@Test
	public void testVectorSearch(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<Article> articles = em.createSelectionQuery(
					"from Article a where a.published order by cosine_distance(a.embedding, :vec)", Article.class )
					.setParameter( "vec", QUERY ).getResultList();
			assertEquals( List.of( "Pinecone", "Hibernate" ), articles.stream().map( article -> article.title ).toList() );
			assertArrayEquals( V2, articles.get( 0 ).embedding );
		} );
	}

	@Test
	public void testNativeQuery(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final PineconeGet query = new PineconeGet( "article" );
			query.addField( "title" );
			query.setWhere( "{\"rating\":{\"$gte\":3}}" );
			final List<String> results =
					em.createNativeQuery( PineconeJsonHelper.serializeDefinition( query ), String.class )
							.getResultList();
			assertEquals( List.of( "Hibernate", "Pinecone" ), results.stream().sorted().toList() );
		} );
	}

	/**
	 * Pinecone can't store null, so a null value is stored by leaving out the metadata key.
	 */
	@Test
	public void testNullValues(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Draft" ), storedAs( em, "{\"rating\":{\"$exists\":false}}" ) );
			assertEquals( List.of( "Draft" ), titles( em.createSelectionQuery(
					"from Article a where a.rating is null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Pinecone" ), titles( em.createSelectionQuery(
					"from Article a where a.rating is not null", Article.class ).getResultList() ) );
			// A comparison is not true for null
			assertEquals( List.of( "Pinecone" ), titles( em.createSelectionQuery(
					"from Article a where a.rating <> 5", Article.class ).getResultList() ) );
			assertEquals( List.of( "Pinecone" ), titles( em.createSelectionQuery(
					"from Article a where a.rating not in (5, 4)", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where not (a.rating <= 3)", Article.class ).getResultList() ) );
			final Article draft = em.find( Article.class, 3L );
			assertNull( draft.rating );
			assertNull( draft.years );
			assertNull( draft.document );
			// Setting a value to null removes the metadata key
			final Article pinecone = em.find( Article.class, 2L );
			pinecone.rating = null;
		} );
		scope.inTransaction( em -> {
			assertEquals( List.of( "Draft", "Pinecone" ), storedAs( em, "{\"rating\":{\"$exists\":false}}" ) );
			assertNull( em.find( Article.class, 2L ).rating );
			assertEquals( 1, em.createMutationQuery( "update Article a set a.document = null where a.title = 'Hibernate'" )
					.executeUpdate() );
			assertEquals( List.of( "Draft", "Hibernate" ), storedAs( em, "{\"content\":{\"$exists\":false}}" ) );
		} );
	}

	/**
	 * Pinecone only has lists of strings, so the elements of other arrays are stored as strings.
	 */
	@Test
	public void testNonStringArray(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), storedAs( em, "{\"years\":{\"$in\":[\"2024\"]}}" ) );
			assertArrayEquals( new Integer[] { 2001, 2024 }, em.find( Article.class, 1L ).years );
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where array_contains(a.years, 2024)", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Pinecone" ), titles( em.createSelectionQuery(
					"from Article a where array_intersects(a.years, :years)", Article.class )
					.setParameter( "years", new Integer[] { 2019, 2001 } ).getResultList() ) );
			assertEquals( List.of( "Draft", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where array_contains(a.tags, 'java')", Article.class ).getResultList() ) );
		} );
	}

	/**
	 * Pinecone can only compare numbers by range, so temporal values are stored as milliseconds since the epoch.
	 */
	@Test
	public void testTemporalValues(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), storedAs( em, "{\"created\":{\"$eq\":990612930123}}" ) );
			final Article article = em.find( Article.class, 1L );
			assertEquals( Instant.parse( "2001-05-23T10:15:30.123Z" ), article.created );
			assertArrayEquals( new LocalDate[] { LocalDate.of( 2001, 5, 23 ), LocalDate.of( 2024, 12, 2 ) }, article.releases );
			assertEquals( List.of( "Pinecone" ), titles( em.createSelectionQuery(
					"from Article a where a.created > :instant", Article.class )
					.setParameter( "instant", Instant.parse( "2010-01-01T00:00:00Z" ) ).getResultList() ) );
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where a.created between :from and :to", Article.class )
					.setParameter( "from", Instant.parse( "2001-05-23T10:15:30.123Z" ) )
					.setParameter( "to", Instant.parse( "2018-12-31T23:59:59.999Z" ) ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Pinecone" ), titles( em.createSelectionQuery(
					"from Article a where a.created <= :instant", Article.class )
					.setParameter( "instant", Instant.parse( "2019-01-01T00:00:00Z" ) ).getResultList() ) );
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where array_contains(a.releases, :date)", Article.class )
					.setParameter( "date", LocalDate.of( 2024, 12, 2 ) ).getResultList() ) );
		} );
	}

	/**
	 * A long text is stored as metadata like any other string.
	 */
	@Test
	public void testLongText(SessionFactoryScope scope) {
		final String text = "Lorem ipsum dolor sit amet. ".repeat( 1000 );
		scope.inTransaction( em -> em.find( Article.class, 3L ).document = text );
		scope.inTransaction( em -> {
			assertEquals( text, em.find( Article.class, 3L ).document );
			assertEquals( List.of( "Draft" ), titles( em.createSelectionQuery(
					"from Article a where a.document = :text", Article.class )
					.setParameter( "text", text ).getResultList() ) );
		} );
	}

	/**
	 * Pinecone can't update or delete by filter, so the driver selects the ids of the matching records first.
	 */
	@Test
	public void testMutationQueries(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery( "update Article a set a.rating = 4 where a.published" ).executeUpdate() );
			assertEquals( 0, em.createMutationQuery( "update Article a set a.rating = 1 where a.rating > 4" ).executeUpdate() );
			assertEquals( 1, em.createMutationQuery( "delete from Article a where not a.published" ).executeUpdate() );
			assertEquals( 0, em.createMutationQuery( "delete from Article a where a.id = 3" ).executeUpdate() );
			assertEquals( 2L, em.createSelectionQuery( "select count(*) from Article a", Long.class ).getSingleResult() );
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 1L );
			assertEquals( 4, article.rating );
			// The other columns are retained
			assertEquals( "Hibernate", article.title );
			assertArrayEquals( V1, article.embedding );
			assertEquals( 2, em.createMutationQuery( "delete from Article a" ).executeUpdate() );
		} );
	}

	/**
	 * The <code>deleteByFilter=native</code> URL parameter lets the driver delete by filter in a single request,
	 * which Pinecone Local rejects, unlike the Pinecone service.
	 */
	@Test
	public void testNativeDeleteByFilter(SessionFactoryScope scope) throws SQLException {
		final String url = (String) scope.getSessionFactory().getProperties().get( AvailableSettings.URL );
		final PineconeDelete delete = new PineconeDelete( "article" );
		delete.setWhere( "{\"published\":{\"$eq\":false}}" );
		try ( Connection connection = new PineconeDriver().connect( url + "&deleteByFilter=native", new Properties() );
				Statement statement = connection.createStatement() ) {
			final String message = assertThrows(
					SQLException.class,
					() -> statement.executeUpdate( PineconeJsonHelper.serializeDefinition( delete ) )
			).getMessage();
			assertTrue( message.contains( "do not support deleting with metadata filtering" ), message );
		}
		try ( Connection connection = new PineconeDriver().connect( url, new Properties() );
				Statement statement = connection.createStatement() ) {
			assertEquals( 1, statement.executeUpdate( PineconeJsonHelper.serializeDefinition( delete ) ) );
		}
	}

	/**
	 * An upsert replaces the whole record.
	 */
	@Test
	public void testNativeUpsert(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final PineconeUpsert upsert = new PineconeUpsert( "article" );
			final var record = upsert.addRecord();
			record.put( "#id", new PineconeNumberValue( 2 ) );
			record.put( "title", new PineconeStringValue( "Pinecone DB" ) );
			record.put( "published", PineconeJsonHelper.parseValue( "true" ) );
			record.put( "#embedding", PineconeJsonHelper.parseValue( "[4,5,6]" ) );
			assertEquals( 1, em.createNativeMutationQuery( PineconeJsonHelper.serializeDefinition( upsert ) ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			assertEquals( "Pinecone DB", article.title );
			assertNull( article.rating );
			assertNull( article.document );
		} );
	}

	/**
	 * The titles of the articles that match the given Pinecone filter.
	 */
	private static List<String> storedAs(Session session, String filter) {
		final PineconeGet query = new PineconeGet( "article" );
		query.addField( "title" );
		query.setWhere( filter );
		return session.createNativeQuery( PineconeJsonHelper.serializeDefinition( query ), String.class )
				.getResultList().stream().sorted().toList();
	}

	private static Throwable rootCause(Throwable throwable) {
		while ( throwable.getCause() != null && throwable.getCause() != throwable ) {
			throwable = throwable.getCause();
		}
		return throwable;
	}

	// Only a vector search returns the records in a defined order
	private static List<String> titles(List<Article> articles) {
		return articles.stream().map( article -> article.title ).sorted().toList();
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
		LocalDate[] releases;
		@Column(name = "content")
		@JdbcTypeCode(SqlTypes.LONG32VARCHAR)
		String document;
		// The only vector column is mapped to the vector of the Pinecone record, regardless of its name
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
				String document,
				float[] embedding) {
			this.id = id;
			this.title = title;
			this.rating = rating;
			this.published = published;
			this.tags = tags;
			this.years = years;
			this.document = document;
			this.embedding = embedding;
		}
	}
}
