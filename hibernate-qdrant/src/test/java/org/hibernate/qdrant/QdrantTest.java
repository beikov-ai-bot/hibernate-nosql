/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import org.hibernate.Session;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.qdrant.internal.QdrantNativeQueryInterpreter;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.qdrant.jdbc.QdrantNumberValue;
import org.hibernate.qdrant.jdbc.QdrantStringValue;
import org.hibernate.qdrant.jdbc.QdrantGet;
import org.hibernate.qdrant.jdbc.QdrantUpsert;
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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the behavior that is specific to Qdrant.
 * The behavior that is common to all stores is covered by the {@code hibernate-basic-tests}
 * and {@code hibernate-vector-tests} modules.
 */
@DomainModel(annotatedClasses = { QdrantTest.Article.class, QdrantTest.Tag.class })
@SessionFactory
@ServiceRegistry(
		settings = {
				@Setting(name = AvailableSettings.NATIVE_IGNORE_JDBC_PARAMETERS, value = "true")
		},
		services = {
				@ServiceRegistry.Service(role = NativeQueryInterpreter.class, impl = QdrantNativeQueryInterpreter.class)
		}
)
@RequiresDialect(value = QdrantDialect.class)
public class QdrantTest {

	private static final float[] V1 = new float[] { 1, 2, 3 };
	private static final float[] V2 = new float[] { 4, 5, 6 };
	private static final float[] V3 = new float[] { -1, 0, 2 };
	private static final float[] QUERY = new float[] { 1, 1, 1 };

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new Article( 1L, "Hibernate", 5, true, new String[] { "java", "orm" },
					"Hibernate is an object relational mapper for Java", V1, new float[] { 0, 1 } ) );
			em.persist( new Article( 2L, "Qdrant", 3, true, new String[] { "vector", "search" },
					"Qdrant is a vector database for embeddings", V2, new float[] { 3, 4 } ) );
			em.persist( new Article( 3L, "Draft", 1, false, new String[] { "java" }, null, V3, null ) );
		} );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testDistanceFunctionNotMatchingMetric(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The content vector uses the cosine metric
			final Exception exception = assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by euclidean_distance(a.embedding, :vec)", Article.class )
					.setParameter( "vec", QUERY ).getResultList() );
			assertTrue( rootCause( exception ).getMessage().contains( "requires the metric [l2]" ), exception.toString() );
			// The metric is known per vector column
			final Exception otherException = assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by cosine_distance(a.titleEmbedding, :vec)", Article.class )
					.setParameter( "vec", new float[] { 1, 1 } ).getResultList() );
			assertTrue( rootCause( otherException ).getMessage().contains( "uses the metric [l2]" ), otherException.toString() );
		} );
	}

	@Test
	public void testNamedVectors(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Every vector column is a named vector with its own metric
			assertEquals( List.of( "Qdrant", "Hibernate", "Draft" ), titles( em.createSelectionQuery(
					"from Article a order by cosine_distance(a.embedding, :vec)", Article.class )
					.setParameter( "vec", QUERY ).getResultList() ) );
			// A point that has no value for the vector is not found by a search on that vector
			assertEquals( List.of( "Qdrant", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a order by euclidean_distance(a.titleEmbedding, :vec)", Article.class )
					.setParameter( "vec", new float[] { 3, 3 } ).getResultList() ) );
			final List<Double> distances = em.createSelectionQuery(
					"select euclidean_distance(a.titleEmbedding, :vec) from Article a where a.published order by euclidean_distance(a.titleEmbedding, :vec)", Double.class )
					.setParameter( "vec", new float[] { 3, 3 } ).getResultList();
			assertEquals( 2, distances.size() );
			assertEquals( 1d, distances.get( 0 ), 0.0001d );
			assertEquals( Math.sqrt( 13 ), distances.get( 1 ), 0.0001d );
			assertEquals( List.of( "Draft" ), titles( em.createSelectionQuery(
					"from Article a where a.titleEmbedding is null", Article.class ).getResultList() ) );
			assertEquals( 1, em.createMutationQuery( "update Article a set a.titleEmbedding = :vec where a.title = 'Draft'" )
					.setParameter( "vec", new float[] { 3, 3 } ).executeUpdate() );
			assertEquals( List.of(), titles( em.createSelectionQuery(
					"from Article a where a.titleEmbedding is null", Article.class ).getResultList() ) );
		} );
	}

	@Test
	public void testReadVectors(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			// Qdrant normalizes the vectors that use the cosine metric when storing them
			final float norm = (float) Math.sqrt( 4 * 4 + 5 * 5 + 6 * 6 );
			assertArrayEquals( new float[] { 4 / norm, 5 / norm, 6 / norm }, article.embedding, 0.000001f );
			// Vectors that use another metric are stored as they are
			assertArrayEquals( new float[] { 3, 4 }, article.titleEmbedding );
			assertNull( em.find( Article.class, 3L ).titleEmbedding );
		} );
	}

	@Test
	public void testOrderBy(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Ordering requires a payload index on the column that supports range conditions
			assertEquals( List.of( "Draft", "Qdrant", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a order by a.rating", Article.class ).getResultList() ) );
			assertEquals( List.of( "Qdrant" ), titles( em.createSelectionQuery(
					"from Article a order by a.rating desc", Article.class ).setFirstResult( 1 ).setMaxResults( 1 ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Qdrant" ), titles( em.createSelectionQuery(
					"from Article a where a.published order by a.rating desc", Article.class ).getResultList() ) );
		} );
	}

	@Test
	public void testLike(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where a.title like 'Hiber%'", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where a.title like :pattern", Article.class )
					.setParameter( "pattern", "%bern%" ).getResultList() ) );
			assertEquals( List.of( "Qdrant" ), titles( em.createSelectionQuery(
					"from Article a where a.title like 'Qdrant'", Article.class ).getResultList() ) );
			assertEquals( List.of( "Qdrant", "Draft" ), titles( em.createSelectionQuery(
					"from Article a where a.title not like 'Hiber%'", Article.class ).getResultList() ) );
			// A null value matches neither a pattern nor its negation
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where a.document not like '%vector%'", Article.class ).getResultList() ) );
		} );
	}

	@Test
	public void testUnsupportedQueries(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Qdrant can only order by a column that has a payload index which supports range conditions
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by a.title", Article.class ).getResultList() );
			// Qdrant only supports matching a whole string, a prefix or a substring
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.title like 'H_bernate'", Article.class ).getResultList() );
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.title like '%nate'", Article.class ).getResultList() );
			// The pattern must be known to the driver
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.document like a.title", Article.class ).getResultList() );
		} );
	}

	/**
	 * The titles of the articles that the given Qdrant filter matches.
	 */
	private static List<String> matching(Session session, String filter) {
		final QdrantGet query = new QdrantGet( "Article" );
		query.addField( "title" );
		query.setWhere( filter );
		return session.createNativeQuery( QdrantJsonHelper.serializeDefinition( query ), String.class ).getResultList();
	}

	private static Throwable rootCause(Throwable throwable) {
		while ( throwable.getCause() != null && throwable.getCause() != throwable ) {
			throwable = throwable.getCause();
		}
		return throwable;
	}

	@Test
	public void testNativeQueryLabels(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final QdrantGet query = new QdrantGet( "Article" );
			// The key is the label of the column of the result, and the value the field, where empty means the label
			query.addField( "id", "#id" );
			query.addField( "title" );
			query.addField( "stars", "rating" );
			query.setWhere( "{\"key\":\"title\",\"match\":{\"value\":\"Qdrant\"}}" );
			final String json = QdrantJsonHelper.serializeDefinition( query );
			assertTrue( json.contains( "\"fields\":{\"id\":\"#id\",\"title\":\"\",\"stars\":\"rating\"}" ), json );
			final Tuple tuple = em.createNativeQuery( json, Tuple.class ).getSingleResult();
			assertEquals( 2L, ( (Number) tuple.get( "id" ) ).longValue() );
			assertEquals( "Qdrant", tuple.get( "title" ) );
			assertEquals( 3L, ( (Number) tuple.get( "stars" ) ).longValue() );

			// The same field can be returned under different labels
			final QdrantGet twice = new QdrantGet( "Article" );
			twice.addField( "title" );
			twice.addField( "name", "title" );
			twice.setWhere( "{\"key\":\"title\",\"match\":{\"value\":\"Qdrant\"}}" );
			final Tuple twiceTuple = em.createNativeQuery( QdrantJsonHelper.serializeDefinition( twice ), Tuple.class )
					.getSingleResult();
			assertEquals( "Qdrant", twiceTuple.get( "title" ) );
			assertEquals( "Qdrant", twiceTuple.get( "name" ) );
		} );
	}

	@Test
	public void testNativeFilterConditions(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// At least two of the three conditions must match
			assertEquals( List.of( "Hibernate", "Qdrant" ), matching( em, "{\"min_should\":{\"conditions\":["
					+ "{\"key\":\"published\",\"match\":{\"value\":true}},"
					+ "{\"key\":\"rating\",\"range\":{\"gte\":5}},"
					+ "{\"key\":\"tags\",\"match\":{\"value\":\"vector\"}}],\"min_count\":2}}" ) );
			// The conditions on the presence of a payload entry can also be given as flag of a field condition
			assertEquals( List.of( "Draft" ), matching( em, "{\"key\":\"content\",\"is_empty\":true}" ) );
			assertEquals( List.of( "Hibernate", "Qdrant" ), matching( em, "{\"key\":\"content\",\"is_empty\":false}" ) );
			assertEquals( List.of( "Hibernate", "Qdrant", "Draft" ), matching( em, "{\"key\":\"content\",\"is_null\":false}" ) );
			// The except condition matches the points that have a value other than the given ones,
			// which a point without a value has not, and an array with another value has
			assertEquals( List.of( "Hibernate", "Qdrant" ), matching( em, "{\"key\":\"tags\",\"match\":{\"except\":[\"java\"]}}" ) );
			assertEquals( List.of( "Hibernate", "Draft" ), matching( em, "{\"key\":\"rating\",\"match\":{\"except\":[3]}}" ) );
			// The negation of any matches a point without a value, but not an array that contains a value
			assertEquals( List.of( "Qdrant" ), matching( em, "{\"key\":\"tags\",\"match\":{\"not_any\":[\"java\"]}}" ) );
			assertEquals( List.of( "Hibernate", "Draft" ), matching( em, "{\"key\":\"rating\",\"match\":{\"not_any\":[3]}}" ) );
			// The slices of the id space are disjoint and cover all points
			final List<String> slices = new ArrayList<>( matching( em, "{\"slice\":{\"total\":2,\"index\":0}}" ) );
			slices.addAll( matching( em, "{\"slice\":{\"total\":2,\"index\":1}}" ) );
			assertEquals( List.of( "Draft", "Hibernate", "Qdrant" ), slices.stream().sorted().toList() );
		} );
	}

	@Test
	public void testNativeEntityQuery(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The labels make the result match the columns of the entity
			final QdrantGet query = new QdrantGet( "Article" );
			query.addField( "id", "#id" );
			query.addField( "title" );
			query.addField( "rating" );
			query.addField( "published" );
			query.addField( "tags" );
			query.addField( "content" );
			query.addField( "content_vector", "#vector:content_vector" );
			query.addField( "title_vector", "#vector:title_vector" );
			query.setWhere( "{\"key\":\"title\",\"match\":{\"value\":\"Qdrant\"}}" );
			final Article article = em.createNativeQuery( QdrantJsonHelper.serializeDefinition( query ), Article.class )
					.getSingleResult();
			assertEquals( 2L, article.id );
			assertEquals( "Qdrant", article.title );
			assertEquals( 3, article.rating );
			assertArrayEquals( new String[] { "vector", "search" }, article.tags );
			assertEquals( 3, article.embedding.length );
		} );
	}

	@Test
	public void testNativeQuery(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// A native query uses the filter syntax of the Qdrant REST API
			assertEquals( List.of( "Hibernate", "Qdrant" ), matching( em, "{\"key\":\"rating\",\"range\":{\"gte\":3}}" ) );
			assertEquals( List.of( "Draft" ),
					matching( em, "{\"must_not\":[{\"key\":\"published\",\"match\":{\"value\":true}}]}" ) );
			final QdrantGet query = new QdrantGet( "Article" );
			// The id of a point has a reserved name
			query.addField( "#id" );
			query.addField( "title" );
			query.setWhere( "{\"key\":\"content\",\"match\":{\"text\":\"vector database\"}}" );
			final List<Object[]> results =
					em.createNativeQuery( QdrantJsonHelper.serializeDefinition( query ), Object[].class )
							.getResultList();
			assertEquals( 1, results.size() );
			assertEquals( 2L, ( (Number) results.get( 0 )[0] ).longValue() );
			assertEquals( "Qdrant", results.get( 0 )[1] );
		} );
	}

	@Test
	public void testNullValues(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final String ratingIsNull = "{\"is_empty\":{\"key\":\"rating\"}}";
			final String tagsIsNull = "{\"is_empty\":{\"key\":\"tags\"}}";
			assertEquals( List.of(), matching( em, ratingIsNull ) );
			// A null value is a payload key that is absent. The number of affected points is counted
			assertEquals( 1, em.createMutationQuery( "update Article a set a.rating = null where a.id = 1" ).executeUpdate() );
			assertEquals( 2, em.createMutationQuery( "update Article a set a.tags = :tags where a.id in (1, 2)" )
					.setParameter( "tags", null, String[].class ).executeUpdate() );
			assertEquals( List.of( "Hibernate" ), matching( em, ratingIsNull ) );
			assertEquals( List.of( "Hibernate", "Qdrant" ), matching( em, tagsIsNull ) );
			assertEquals( List.of( "Qdrant", "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.rating <> 7", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Qdrant", "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.rating is distinct from 7", Article.class ).getResultList() ) );
			assertEquals( 1, em.createMutationQuery( "update Article a set a.rating = 4 where a.title = 'Hibernate'" ).executeUpdate() );
			assertEquals( 0, em.createMutationQuery( "update Article a set a.rating = 4 where a.title = 'None'" ).executeUpdate() );
			assertEquals( List.of(), matching( em, ratingIsNull ) );
			assertEquals( List.of( "Hibernate", "Qdrant" ), titles(
					em.createSelectionQuery( "from Article a where a.tags is null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.tags is not null", Article.class ).getResultList() ) );
			assertNull( em.find( Article.class, 2L ).tags );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.published <> true", Article.class ).getResultList() ) );
			assertEquals( List.of(), titles(
					em.createSelectionQuery( "from Article a where a.published is null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Qdrant", "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.published is not null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Qdrant" ), titles(
					em.createSelectionQuery( "from Article a where a.published is not distinct from :published", Article.class )
							.setParameter( "published", true ).getResultList() ) );
			assertEquals( List.of(), titles(
					em.createSelectionQuery( "from Article a where a.published is not distinct from :published", Article.class )
							.setParameter( "published", null, Boolean.class ).getResultList() ) );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.document is not distinct from :document", Article.class )
							.setParameter( "document", null, String.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Qdrant" ), titles(
					em.createSelectionQuery( "from Article a where a.document is distinct from :document", Article.class )
							.setParameter( "document", null, String.class ).getResultList() ) );
		} );
	}

	@Test
	public void testMutationQueries(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery( "update Article a set a.rating = 9 where a.published" ).executeUpdate() );
			assertEquals( 2, em.createMutationQuery( "delete from Article a where a.rating = 9" ).executeUpdate() );
			assertEquals( 0, em.createMutationQuery( "delete from Article a where a.rating = 9" ).executeUpdate() );
			// Only the points that exist are counted
			assertEquals( 1, em.createMutationQuery( "delete from Article a where a.id in (2, 3)" ).executeUpdate() );
			assertEquals( 0, em.createMutationQuery( "update Article a set a.rating = 1 where a.id = 2" ).executeUpdate() );
			assertEquals( List.of(), titles(
					em.createSelectionQuery( "from Article a", Article.class ).getResultList() ) );
		} );
	}

	@Test
	public void testUpdateOfFilteredColumn(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertNotNull( em.find( Article.class, 1L ).titleEmbedding );
			em.clear();
			// The update consists of multiple operations, which must all apply to the points that matched initially,
			// even though the first operation makes them not match anymore
			assertEquals( 2, em.createMutationQuery(
					"update Article a set a.published = false, a.rating = 0, a.titleEmbedding = null where a.published" )
					.executeUpdate() );
			assertEquals( 0, em.createMutationQuery(
					"update Article a set a.rating = 9, a.titleEmbedding = null where a.published" ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			for ( long id = 1; id <= 2; id++ ) {
				final Article article = em.find( Article.class, id );
				assertEquals( 0, article.rating );
				assertNull( article.titleEmbedding );
			}
			assertEquals( 1, em.find( Article.class, 3L ).rating );
			assertEquals( 2, em.createMutationQuery( "delete from Article a where a.rating = 0" ).executeUpdate() );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a", Article.class ).getResultList() ) );
		} );
	}

	@Test
	public void testNativeUpsert(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final QdrantUpsert upsert = new QdrantUpsert( "Article" );
			final var record = upsert.addRecord();
			record.put( "#id", new QdrantNumberValue( 2 ) );
			record.put( "title", new QdrantStringValue( "Qdrant DB" ) );
			record.put( "published", QdrantJsonHelper.parseValue( "true" ) );
			// A named vector is addressed through a prefix, every other name is a payload key
			record.put( "#vector:content_vector", QdrantJsonHelper.parseValue( "[4,5,6]" ) );
			assertEquals( 1, em.createNativeMutationQuery( QdrantJsonHelper.serializeDefinition( upsert ) ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			assertEquals( "Qdrant DB", article.title );
			// An upsert replaces the whole point
			assertNull( article.rating );
			assertNull( article.document );
			assertNull( article.titleEmbedding );
		} );
	}

	@Test
	public void testUuidId(SessionFactoryScope scope) {
		final UUID id = UUID.randomUUID();
		scope.inTransaction( em -> em.persist( new Tag( id, "java" ) ) );
		scope.inTransaction( em -> {
			assertEquals( "java", em.find( Tag.class, id ).name );
			assertEquals( id, em.createSelectionQuery( "select t.id from Tag t where t.name = 'java'", UUID.class )
					.getSingleResult() );
			assertEquals( 1, em.createSelectionQuery( "from Tag t where t.id = :id", Tag.class )
					.setParameter( "id", id ).getResultList().size() );
		} );
	}

	@Test
	public void testNegativeId(SessionFactoryScope scope) {
		// The id of a point is an unsigned integer
		final Exception exception = assertThrows( Exception.class, () -> scope.inTransaction(
				em -> em.persist( new Article( -1L, "Negative", 1, true, null, null, V1, null ) ) ) );
		assertTrue( rootCause( exception ).getMessage().contains( "non-negative" ), exception.toString() );
	}

	private static List<String> titles(List<Article> articles) {
		return articles.stream().map( article -> article.title ).toList();
	}

	@Entity(name = "Article")
	@Table(name = "Article", indexes = {
			// The payload index allows to order by the column
			@Index(name = "article_rating", columnList = "rating"),
			@Index(name = "article_title_vector", columnList = "title_vector", options = "metric=l2")
	})
	public static class Article {

		@Id
		Long id;
		String title;
		Integer rating;
		boolean published;
		String[] tags;
		@Column(name = "content")
		@JdbcTypeCode(SqlTypes.LONG32VARCHAR)
		String document;
		// Every vector column is mapped to a named vector, which uses the cosine metric by default
		@Column(name = "content_vector", nullable = false)
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
		@Column(name = "title_vector")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 2)
		float[] titleEmbedding;

		public Article() {
		}

		public Article(
				Long id,
				String title,
				Integer rating,
				boolean published,
				String[] tags,
				String document,
				float[] embedding,
				float[] titleEmbedding) {
			this.id = id;
			this.title = title;
			this.rating = rating;
			this.published = published;
			this.tags = tags;
			this.document = document;
			this.embedding = embedding;
			this.titleEmbedding = titleEmbedding;
		}
	}

	@Entity(name = "Tag")
	@Table(name = "Tag")
	public static class Tag {

		@Id
		UUID id;
		String name;

		public Tag() {
		}

		public Tag(UUID id, String name) {
			this.id = id;
			this.name = name;
		}
	}
}
