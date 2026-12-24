/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.Session;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.chroma.internal.ChromaNativeQueryInterpreter;
import org.hibernate.chroma.jdbc.ChromaJsonHelper;
import org.hibernate.chroma.jdbc.ChromaNumberValue;
import org.hibernate.chroma.jdbc.ChromaStringValue;
import org.hibernate.chroma.jdbc.ChromaGet;
import org.hibernate.chroma.jdbc.ChromaUpsert;
import org.hibernate.engine.query.spi.NativeQueryInterpreter;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the behavior that is specific to Chroma.
 * The behavior that is common to all stores is covered by the {@code hibernate-basic-tests}
 * and {@code hibernate-vector-tests} modules.
 */
@DomainModel(annotatedClasses = ChromaTest.Article.class)
@SessionFactory
@ServiceRegistry(
		settings = {
				@Setting(name = AvailableSettings.NATIVE_IGNORE_JDBC_PARAMETERS, value = "true")
		},
		services = {
				@ServiceRegistry.Service(role = NativeQueryInterpreter.class, impl = ChromaNativeQueryInterpreter.class)
		}
)
@RequiresDialect(value = ChromaDialect.class)
public class ChromaTest {

	private static final float[] V1 = new float[] { 1, 2, 3 };
	private static final float[] V2 = new float[] { 4, 5, 6 };
	private static final float[] V3 = new float[] { -1, 0, 2 };
	private static final float[] QUERY = new float[] { 1, 1, 1 };

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new Article( 1L, "Hibernate", 5, true, new String[] { "java", "orm" },
					"Hibernate is an object relational mapper for Java", V1 ) );
			em.persist( new Article( 2L, "Chroma", 3, true, new String[] { "vector", "search" },
					"Chroma is a vector store for embeddings", V2 ) );
			em.persist( new Article( 3L, "Draft", 1, false, new String[] { "java" }, null, V3 ) );
		} );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testDistanceFunctionNotMatchingMetric(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The Article collection uses the cosine metric
			final Exception exception = assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by euclidean_distance(a.embedding, :vec)", Article.class )
					.setParameter( "vec", QUERY ).getResultList() );
			assertTrue( rootCause( exception ).getMessage().contains( "requires the metric [l2]" ), exception.toString() );
		} );
	}

	@Test
	public void testUnsupportedQueries(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Chroma can only order by the distance of a vector search
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by a.title", Article.class ).getResultList() );
			// Chroma only supports pattern matching on the document
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.title like '%bern%'", Article.class ).getResultList() );
			// The pattern must be known to the driver
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.document like a.title", Article.class ).getResultList() );
		} );
	}

	/**
	 * The titles of the articles for which the given JSON value is stored for the column.
	 */
	private static List<String> storedAs(Session session, String column, String json) {
		final ChromaGet query = new ChromaGet( "Article" );
		query.addField( "title" );
		query.setWhere( "{\"" + column + "\":{\"$eq\":" + json + "}}" );
		return session.createNativeQuery( ChromaJsonHelper.serializeDefinition( query ), String.class ).getResultList();
	}

	private static Throwable rootCause(Throwable throwable) {
		while ( throwable.getCause() != null && throwable.getCause() != throwable ) {
			throwable = throwable.getCause();
		}
		return throwable;
	}

	@Test
	public void testNativeQuery(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final ChromaGet query = new ChromaGet( "Article" );
			query.addField( "title" );
			query.setWhere( "{\"rating\":{\"$gte\":3}}" );
			final List<String> results =
					em.createNativeQuery( ChromaJsonHelper.serializeDefinition( query ), String.class )
							.getResultList();
			assertEquals( List.of( "Hibernate", "Chroma" ), results );
		} );
	}

	@Test
	public void testNativeEntityQuery(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The key is the label of the column of the result, and the value the field, where empty means the label.
			// The labels make the result match the columns of the entity
			final ChromaGet query = new ChromaGet( "Article" );
			query.addField( "id", "#id" );
			query.addField( "title" );
			query.addField( "rating" );
			query.addField( "published" );
			query.addField( "tags" );
			query.addField( "content", "#document" );
			query.addField( "content_vector", "#embedding" );
			query.setWhere( "{\"title\":{\"$eq\":\"Chroma\"}}" );
			final String json = ChromaJsonHelper.serializeDefinition( query );
			assertTrue( json.contains( "\"fields\":{\"id\":\"#id\",\"title\":\"\"," ), json );
			final Article article = em.createNativeQuery( json, Article.class ).getSingleResult();
			assertEquals( 2L, article.id );
			assertEquals( "Chroma", article.title );
			assertEquals( 3, article.rating );
			assertArrayEquals( new String[] { "vector", "search" }, article.tags );
			assertEquals( "Chroma is a vector store for embeddings", article.document );
			assertEquals( 3, article.embedding.length );

			// The same field can be returned under different labels
			final ChromaGet twice = new ChromaGet( "Article" );
			twice.addField( "title" );
			twice.addField( "name", "title" );
			twice.setWhere( "{\"title\":{\"$eq\":\"Chroma\"}}" );
			final Object[] row = em.createNativeQuery( ChromaJsonHelper.serializeDefinition( twice ), Object[].class )
					.getSingleResult();
			assertEquals( "Chroma", row[0] );
			assertEquals( "Chroma", row[1] );
		} );
	}

	@Test
	public void testNativeQueryOnDocument(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final ChromaGet query = new ChromaGet( "Article" );
			// The long text column is stored as the Chroma document, not as metadata
			// The id, the document and the embedding of a record have reserved names
			query.addField( "#id" );
			query.addField( "title" );
			query.addField( "#document" );
			query.setWhere( "{\"#document\":{\"$contains\":\"vector store\"}}" );
			final List<Object[]> results =
					em.createNativeQuery( ChromaJsonHelper.serializeDefinition( query ), Object[].class )
							.getResultList();
			assertEquals( 1, results.size() );
			assertEquals( "2", results.get( 0 )[0] );
			assertEquals( "Chroma", results.get( 0 )[1] );
			assertEquals( "Chroma is a vector store for embeddings", results.get( 0 )[2] );
		} );
	}

	@Test
	public void testNullValues(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// No record has a null column
			assertEquals( List.of(), storedAs( em, "rating", "false" ) );
			// Null is stored as a value of a different type than the values of the column
			assertEquals( 1, em.createMutationQuery( "update Article a set a.rating = null where a.id = 1" ).executeUpdate() );
			assertEquals( 2, em.createMutationQuery( "update Article a set a.tags = :tags where a.id in (1, 2)" )
					.setParameter( "tags", null, String[].class ).executeUpdate() );
			assertEquals( List.of( "Hibernate" ), storedAs( em, "rating", "false" ) );
			assertEquals( List.of( "Hibernate", "Chroma" ), storedAs( em, "tags", "false" ) );
			assertEquals( 1, em.createMutationQuery( "update Article a set a.rating = 4 where a.title = 'Hibernate'" ).executeUpdate() );
			assertEquals( List.of(), storedAs( em, "rating", "false" ) );
			assertEquals( List.of( "Hibernate", "Chroma" ), titles(
					em.createSelectionQuery( "from Article a where a.tags is null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.tags is not null", Article.class ).getResultList() ) );
			assertNull( em.find( Article.class, 2L ).tags );
			// A column that is not nullable never has such a value
			assertEquals( List.of(), storedAs( em, "published", "\"\"" ) );
			// Predicates that depend on the nullness work for such a column
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.published <> true", Article.class ).getResultList() ) );
			assertEquals( List.of(), titles(
					em.createSelectionQuery( "from Article a where a.published is null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Chroma", "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.published is not null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Chroma" ), titles(
					em.createSelectionQuery( "from Article a where a.published is not distinct from :published", Article.class )
							.setParameter( "published", true ).getResultList() ) );
			assertEquals( List.of(), titles(
					em.createSelectionQuery( "from Article a where a.published is not distinct from :published", Article.class )
							.setParameter( "published", null, Boolean.class ).getResultList() ) );
			// Such a column can't be set to null
			assertThrows( Exception.class, () -> em.createMutationQuery( "update Article a set a.published = :published" )
					.setParameter( "published", null, Boolean.class ).executeUpdate() );
		} );
	}

	@Test
	public void testNativeUpsert(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final ChromaUpsert upsert = new ChromaUpsert( "Article" );
			final var record = upsert.addRecord();
			record.put( "#id", new ChromaNumberValue( 2 ) );
			record.put( "title", new ChromaStringValue( "Chroma DB" ) );
			record.put( "#embedding", ChromaJsonHelper.parseValue( "[4,5,6]" ) );
			assertEquals( 1, em.createNativeMutationQuery( ChromaJsonHelper.serializeDefinition( upsert ) ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			assertEquals( "Chroma DB", article.title );
			// Columns that are not part of the upsert are retained
			assertEquals( 3, article.rating );
			assertEquals( "Chroma is a vector store for embeddings", article.document );
		} );
	}

	private static List<String> titles(List<Article> articles) {
		return articles.stream().map( article -> article.title ).toList();
	}

	@Entity(name = "Article")
	@Table(name = "Article")
	public static class Article {

		@Id
		Long id;
		String title;
		Integer rating;
		boolean published;
		String[] tags;
		// The only long text column is mapped to the Chroma document, regardless of its name
		@Column(name = "content")
		@JdbcTypeCode(SqlTypes.LONG32VARCHAR)
		String document;
		// The only vector column is mapped to the Chroma embedding, regardless of its name
		@Column(name = "content_vector", nullable = false)
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;

		public Article() {
		}

		public Article(Long id, String title, Integer rating, boolean published, String[] tags, String document, float[] embedding) {
			this.id = id;
			this.title = title;
			this.rating = rating;
			this.published = published;
			this.tags = tags;
			this.document = document;
			this.embedding = embedding;
		}
	}
}
