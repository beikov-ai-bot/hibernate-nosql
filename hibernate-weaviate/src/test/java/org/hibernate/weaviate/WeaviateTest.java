/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import org.hibernate.Session;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.weaviate.internal.WeaviateNativeQueryInterpreter;
import org.hibernate.weaviate.jdbc.WeaviateAdd;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;
import org.hibernate.weaviate.jdbc.WeaviateNumberValue;
import org.hibernate.weaviate.jdbc.WeaviateStringValue;
import org.hibernate.weaviate.jdbc.WeaviateGet;
import org.hibernate.weaviate.jdbc.WeaviateUpdate;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the behavior that is specific to Weaviate.
 * The behavior that is common to all stores is covered by the {@code hibernate-basic-tests}
 * and {@code hibernate-vector-tests} modules.
 */
@DomainModel(annotatedClasses = { WeaviateTest.Article.class, WeaviateTest.Tag.class, WeaviateTest.Note.class, WeaviateTest.Memo.class })
@SessionFactory(useCollectingStatementInspector = true)
@ServiceRegistry(
		settings = {
				@Setting(name = AvailableSettings.NATIVE_IGNORE_JDBC_PARAMETERS, value = "true")
		},
		services = {
				@ServiceRegistry.Service(role = NativeQueryInterpreter.class, impl = WeaviateNativeQueryInterpreter.class)
		}
)
@RequiresDialect(value = WeaviateDialect.class)
public class WeaviateTest {

	private static final float[] V1 = new float[] { 1, 2, 3 };
	private static final float[] V2 = new float[] { 4, 5, 6 };
	private static final float[] V3 = new float[] { -1, 0, 2 };
	private static final float[] QUERY = new float[] { 1, 1, 1 };

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new Article( 1L, "Hibernate", 5, true, new String[] { "java", "orm" },
					"Hibernate is an object relational mapper for Java", V1, new float[] { 0, 1 } ) );
			em.persist( new Article( 2L, "Weaviate", 3, true, new String[] { "vector", "search" },
					"Weaviate is a vector database for embeddings", V2, new float[] { 3, 4 } ) );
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
			assertEquals( List.of( "Weaviate", "Hibernate", "Draft" ), titles( em.createSelectionQuery(
					"from Article a order by cosine_distance(a.embedding, :vec)", Article.class )
					.setParameter( "vec", QUERY ).getResultList() ) );
			// An object that has no value for the vector is not found by a search on that vector
			assertEquals( List.of( "Weaviate", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a order by euclidean_distance(a.titleEmbedding, :vec)", Article.class )
					.setParameter( "vec", new float[] { 3, 3 } ).getResultList() ) );
			final List<Double> distances = em.createSelectionQuery(
					"select euclidean_distance(a.titleEmbedding, :vec) from Article a where a.published order by euclidean_distance(a.titleEmbedding, :vec)", Double.class )
					.setParameter( "vec", new float[] { 3, 3 } ).getResultList();
			assertEquals( 2, distances.size() );
			assertEquals( 1d, distances.get( 0 ), 0.0001d );
			assertEquals( Math.sqrt( 13 ), distances.get( 1 ), 0.0001d );
			// Weaviate can't filter by the presence of a vector
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.titleEmbedding is null", Article.class ).getResultList() );
			assertEquals( 1, em.createMutationQuery( "update Article a set a.titleEmbedding = :vec where a.title = 'Draft'" )
					.setParameter( "vec", new float[] { 3, 3 } ).executeUpdate() );
			assertEquals( List.of( "Draft", "Weaviate", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a order by euclidean_distance(a.titleEmbedding, :vec)", Article.class )
					.setParameter( "vec", new float[] { 3, 3 } ).getResultList() ) );
		} );
	}

	@Test
	public void testDistanceRestriction(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The distances to the title vectors are 1 and sqrt(13)
			assertEquals( List.of( "Weaviate" ), titles( em.createSelectionQuery(
					"from Article a where euclidean_distance(a.titleEmbedding, :vec) < 2 order by euclidean_distance(a.titleEmbedding, :vec)", Article.class )
					.setParameter( "vec", new float[] { 3, 3 } ).getResultList() ) );
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where euclidean_distance(a.titleEmbedding, :vec) > 2 order by euclidean_distance(a.titleEmbedding, :vec)", Article.class )
					.setParameter( "vec", new float[] { 3, 3 } ).getResultList() ) );
			assertEquals( List.of( "Weaviate", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where euclidean_distance(a.titleEmbedding, :vec) <= 4 order by euclidean_distance(a.titleEmbedding, :vec)", Article.class )
					.setParameter( "vec", new float[] { 3, 3 } ).setMaxResults( 5 ).getResultList() ) );
		} );
	}

	@Test
	public void testReadVectors(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			// Weaviate stores a vector as it is, also if it uses the cosine metric
			assertArrayEquals( V2, article.embedding );
			assertArrayEquals( new float[] { 3, 4 }, article.titleEmbedding );
			assertNull( em.find( Article.class, 3L ).titleEmbedding );
		} );
	}

	@Test
	public void testOrderBy(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Draft", "Weaviate", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a order by a.rating", Article.class ).getResultList() ) );
			assertEquals( List.of( "Weaviate" ), titles( em.createSelectionQuery(
					"from Article a order by a.rating desc", Article.class ).setFirstResult( 1 ).setMaxResults( 1 ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ), titles( em.createSelectionQuery(
					"from Article a where a.published order by a.rating desc", Article.class ).getResultList() ) );
			// Any property can be ordered by, and multiple at once
			assertEquals( List.of( "Draft", "Hibernate", "Weaviate" ), titles( em.createSelectionQuery(
					"from Article a order by a.title", Article.class ).getResultList() ) );
			assertEquals( List.of( "Draft", "Weaviate", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a order by a.published, a.title desc", Article.class ).getResultList() ) );
			assertEquals( List.of( "Draft", "Weaviate", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a order by a.id desc", Article.class ).getResultList() ) );
			// An object without a value comes first in ascending and last in descending order
			assertEquals( List.of( "Draft", "Hibernate", "Weaviate" ), titles( em.createSelectionQuery(
					"from Article a order by a.document", Article.class ).getResultList() ) );
			assertEquals( List.of( "Weaviate", "Hibernate", "Draft" ), titles( em.createSelectionQuery(
					"from Article a order by a.document desc nulls last", Article.class ).getResultList() ) );
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by a.document nulls last", Article.class ).getResultList() );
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
			assertEquals( List.of( "Weaviate" ), titles( em.createSelectionQuery(
					"from Article a where a.title like 'Weaviate'", Article.class ).getResultList() ) );
			assertEquals( List.of( "Weaviate", "Draft" ), titles( em.createSelectionQuery(
					"from Article a where a.title not like 'Hiber%'", Article.class ).getResultList() ) );
			// A null value matches neither a pattern nor its negation
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where a.document not like '%vector%'", Article.class ).getResultList() ) );
			// The wildcards can be anywhere
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where a.title like 'H_ber%te'", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ), titles( em.createSelectionQuery(
					"from Article a where a.title like '%ate'", Article.class ).getResultList() ) );
			// The match is case-sensitive and applies to the whole text
			assertEquals( List.of(), titles( em.createSelectionQuery(
					"from Article a where a.title like 'hiber%'", Article.class ).getResultList() ) );
			assertEquals( List.of(), titles( em.createSelectionQuery(
					"from Article a where a.document like 'Hibernate'", Article.class ).getResultList() ) );
		} );
	}

	@Test
	public void testUnsupportedQueries(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Weaviate has no means to match its wildcard characters literally
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.title like 'Hiber*'", Article.class ).getResultList() );
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.title like :pattern", Article.class )
					.setParameter( "pattern", "Hibernate?" ).getResultList() );
			// The pattern must be known to the driver
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a where a.document like a.title", Article.class ).getResultList() );
			// Only the distance of a vector search can be ordered by, apart from columns
			assertThrows( Exception.class, () -> em.createSelectionQuery(
					"from Article a order by a.rating, cosine_distance(a.embedding, :vec)", Article.class )
					.setParameter( "vec", QUERY ).getResultList() );
		} );
	}

	/**
	 * The titles of the articles that the given Weaviate filter matches.
	 */
	private static List<String> matching(Session session, String filter) {
		final WeaviateGet query = new WeaviateGet( "Article" );
		query.addField( "title" );
		query.setWhere( filter );
		query.addOrderBy( "#id", false );
		return session.createNativeQuery( WeaviateJsonHelper.serializeDefinition( query ), String.class ).getResultList();
	}

	private static Throwable rootCause(Throwable throwable) {
		while ( throwable.getCause() != null && throwable.getCause() != throwable ) {
			throwable = throwable.getCause();
		}
		return throwable;
	}

	private static final String TITLE_IS_WEAVIATE = "{\"path\":[\"title\"],\"operator\":\"Equal\",\"valueText\":\"Weaviate\"}";

	@Test
	public void testNativeQueryLabels(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final WeaviateGet query = new WeaviateGet( "Article" );
			// The key is the label of the column of the result, and the value the field, where empty means the label
			query.addField( "id", "#id" );
			query.addField( "title" );
			query.addField( "stars", "rating" );
			query.setWhere( TITLE_IS_WEAVIATE );
			final String json = WeaviateJsonHelper.serializeDefinition( query );
			assertTrue( json.contains( "\"fields\":{\"id\":\"#id\",\"title\":\"\",\"stars\":\"rating\"}" ), json );
			final Tuple tuple = em.createNativeQuery( json, Tuple.class )
					.addScalar( "id", Long.class )
					.addScalar( "title", String.class )
					.addScalar( "stars", Long.class )
					.getSingleResult();
			assertEquals( 2L, tuple.get( "id" ) );
			assertEquals( "Weaviate", tuple.get( "title" ) );
			assertEquals( 3L, tuple.get( "stars" ) );

			// The same field can be returned under different labels
			final WeaviateGet twice = new WeaviateGet( "Article" );
			twice.addField( "title" );
			twice.addField( "name", "title" );
			twice.setWhere( TITLE_IS_WEAVIATE );
			final Tuple twiceTuple = em.createNativeQuery( WeaviateJsonHelper.serializeDefinition( twice ), Tuple.class )
					.getSingleResult();
			assertEquals( "Weaviate", twiceTuple.get( "title" ) );
			assertEquals( "Weaviate", twiceTuple.get( "name" ) );
		} );
	}

	@Test
	public void testNativeFilterConditions(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// A native query uses the where filter syntax of Weaviate
			assertEquals( List.of( "Hibernate", "Weaviate" ),
					matching( em, "{\"path\":[\"rating\"],\"operator\":\"GreaterThanEqual\",\"valueInt\":3}" ) );
			assertEquals( List.of( "Draft" ), matching( em, "{\"operator\":\"Not\",\"operands\":["
					+ "{\"path\":[\"published\"],\"operator\":\"Equal\",\"valueBoolean\":true}]}" ) );
			assertEquals( List.of( "Hibernate", "Draft" ), matching( em, "{\"operator\":\"Or\",\"operands\":["
					+ "{\"path\":[\"rating\"],\"operator\":\"Equal\",\"valueInt\":5},"
					+ "{\"path\":[\"published\"],\"operator\":\"Equal\",\"valueBoolean\":false}]}" ) );
			// The conditions on the presence of a property
			assertEquals( List.of( "Draft" ), matching( em, "{\"path\":[\"content\"],\"operator\":\"IsNull\",\"valueBoolean\":true}" ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ),
					matching( em, "{\"path\":[\"content\"],\"operator\":\"IsNull\",\"valueBoolean\":false}" ) );
			// The pattern syntax of Weaviate
			assertEquals( List.of( "Hibernate" ), matching( em, "{\"path\":[\"title\"],\"operator\":\"Like\",\"valueText\":\"H?ber*\"}" ) );
			// The conditions on the elements of an array
			assertEquals( List.of( "Hibernate", "Draft" ),
					matching( em, "{\"path\":[\"tags\"],\"operator\":\"ContainsAny\",\"valueText\":[\"java\",\"none\"]}" ) );
			assertEquals( List.of( "Hibernate" ),
					matching( em, "{\"path\":[\"tags\"],\"operator\":\"ContainsAll\",\"valueText\":[\"java\",\"orm\"]}" ) );
			assertEquals( List.of( "Weaviate" ),
					matching( em, "{\"path\":[\"tags\"],\"operator\":\"ContainsNone\",\"valueText\":[\"java\"]}" ) );
			// The id of an object
			assertEquals( List.of( "Weaviate", "Draft" ), matching( em, "{\"path\":[\"id\"],\"operator\":\"GreaterThan\",\"valueInt\":1}" ) );
			assertEquals( List.of( "Weaviate" ), matching( em,
					"{\"path\":[\"id\"],\"operator\":\"Equal\",\"valueText\":\"00000000-0000-0000-8000-000000000002\"}" ) );
		} );
	}

	@Test
	public void testNativeEntityQuery(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// The labels make the result match the columns of the entity
			final WeaviateGet query = new WeaviateGet( "Article" );
			query.addField( "id", "#id" );
			query.addField( "title" );
			query.addField( "rating" );
			query.addField( "views" );
			query.addField( "published" );
			query.addField( "tags" );
			query.addField( "content" );
			query.addField( "content_vector", "#vector:content_vector" );
			query.addField( "title_vector", "#vector:title_vector" );
			query.setWhere( TITLE_IS_WEAVIATE );
			final Article article = em.createNativeQuery( WeaviateJsonHelper.serializeDefinition( query ), Article.class )
					.getSingleResult();
			assertEquals( 2L, article.id );
			assertEquals( "Weaviate", article.title );
			assertEquals( 3, article.rating );
			assertArrayEquals( new String[] { "vector", "search" }, article.tags );
			assertArrayEquals( V2, article.embedding );
		} );
	}

	@Test
	public void testNullValues(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final String ratingIsNull = "{\"path\":[\"rating\"],\"operator\":\"IsNull\",\"valueBoolean\":true}";
			final String tagsIsNull = "{\"path\":[\"tags\"],\"operator\":\"IsNull\",\"valueBoolean\":true}";
			assertEquals( List.of(), matching( em, ratingIsNull ) );
			// A null value is a property that is absent. The number of affected objects is counted
			assertEquals( 1, em.createMutationQuery( "update Article a set a.rating = null where a.id = 1" ).executeUpdate() );
			assertEquals( 2, em.createMutationQuery( "update Article a set a.tags = :tags where a.id in (1, 2)" )
					.setParameter( "tags", null, String[].class ).executeUpdate() );
			assertEquals( List.of( "Hibernate" ), matching( em, ratingIsNull ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ), matching( em, tagsIsNull ) );
			// The other properties and the vectors are retained
			em.clear();
			final Article hibernate = em.find( Article.class, 1L );
			assertNull( hibernate.rating );
			assertNull( hibernate.tags );
			assertEquals( "Hibernate", hibernate.title );
			assertEquals( "Hibernate is an object relational mapper for Java", hibernate.document );
			assertArrayEquals( V1, hibernate.embedding );
			assertArrayEquals( new float[] { 0, 1 }, hibernate.titleEmbedding );
			assertEquals( List.of( "Weaviate", "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.rating <> 7 order by a.id", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Weaviate", "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.rating is distinct from 7 order by a.id", Article.class ).getResultList() ) );
			assertEquals( 1, em.createMutationQuery( "update Article a set a.rating = 4 where a.title = 'Hibernate'" ).executeUpdate() );
			assertEquals( 0, em.createMutationQuery( "update Article a set a.rating = 4 where a.title = 'None'" ).executeUpdate() );
			assertEquals( List.of(), matching( em, ratingIsNull ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ), titles(
					em.createSelectionQuery( "from Article a where a.tags is null order by a.id", Article.class ).getResultList() ) );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.tags is not null", Article.class ).getResultList() ) );
			assertNull( em.find( Article.class, 2L ).tags );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.published <> true", Article.class ).getResultList() ) );
			assertEquals( List.of(), titles(
					em.createSelectionQuery( "from Article a where a.published is null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Weaviate", "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.published is not null order by a.id", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ), titles(
					em.createSelectionQuery( "from Article a where a.published is not distinct from :published order by a.id", Article.class )
							.setParameter( "published", true ).getResultList() ) );
			assertEquals( List.of(), titles(
					em.createSelectionQuery( "from Article a where a.published is not distinct from :published", Article.class )
							.setParameter( "published", null, Boolean.class ).getResultList() ) );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.document is not distinct from :document", Article.class )
							.setParameter( "document", null, String.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ), titles(
					em.createSelectionQuery( "from Article a where a.document is distinct from :document order by a.id", Article.class )
							.setParameter( "document", null, String.class ).getResultList() ) );
		} );
	}

	@Test
	public void testEmptyString(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery( "update Article a set a.document = '' where a.id = 1" ).executeUpdate() );
			// Weaviate considers an empty text to be null, which the dialect tells apart
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a where a.document is null", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ), titles(
					em.createSelectionQuery( "from Article a where a.document is not null order by a.id", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate" ), titles(
					em.createSelectionQuery( "from Article a where a.document = ''", Article.class ).getResultList() ) );
			assertEquals( List.of( "Weaviate" ), titles(
					em.createSelectionQuery( "from Article a where a.document <> ''", Article.class ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Weaviate" ), titles(
					em.createSelectionQuery( "from Article a where a.document like '%' order by a.id", Article.class ).getResultList() ) );
			em.clear();
			assertEquals( "", em.find( Article.class, 1L ).document );
		} );
	}

	@Test
	public void testMutationQueries(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery( "update Article a set a.rating = 9 where a.published" ).executeUpdate() );
			assertEquals( 2, em.createMutationQuery( "delete from Article a where a.rating = 9" ).executeUpdate() );
			assertEquals( 0, em.createMutationQuery( "delete from Article a where a.rating = 9" ).executeUpdate() );
			// Only the objects that exist are counted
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
			// The objects that match are determined before any of them is updated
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
				// The vector was removed, whereas the other one was retained
				assertNull( article.titleEmbedding );
				assertNotNull( article.embedding );
				assertNotNull( article.document );
			}
			assertEquals( 1, em.find( Article.class, 3L ).rating );
			assertEquals( 2, em.createMutationQuery( "delete from Article a where a.rating = 0" ).executeUpdate() );
			assertEquals( List.of( "Draft" ), titles(
					em.createSelectionQuery( "from Article a", Article.class ).getResultList() ) );
		} );
	}

	@Test
	public void testEntityUpdateToNull(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 1L );
			article.rating = null;
			article.titleEmbedding = null;
			article.title = "Hibernate ORM";
		} );
		// Removing a vector requires replacing the object. The update of an entity sets all columns,
		// so the object is replaced with a single request
		assertTrue( inspector.getSqlQueries().stream()
						.anyMatch( sql -> sql.contains( "\"type\":\"UPDATE\"" ) && sql.contains( "\"complete\":true" ) ),
				inspector.getSqlQueries().toString() );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 1L );
			assertEquals( "Hibernate ORM", article.title );
			assertNull( article.rating );
			assertNull( article.titleEmbedding );
			assertEquals( "Hibernate is an object relational mapper for Java", article.document );
			assertArrayEquals( new String[] { "java", "orm" }, article.tags );
			assertArrayEquals( V1, article.embedding );
			assertTrue( article.published );
		} );
		// A stale update is still detected
		assertThrows( Exception.class, () -> scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			em.createMutationQuery( "delete from Article a where a.id = 2" ).executeUpdate();
			article.rating = null;
		} ) );
		// An update query only sets some columns
		inspector.clear();
		scope.inTransaction( em -> em.createMutationQuery( "update Article a set a.document = null where a.id = 1" ).executeUpdate() );
		assertTrue( inspector.getSqlQueries().stream().noneMatch( sql -> sql.contains( "\"complete\":true" ) ),
				inspector.getSqlQueries().toString() );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 1L );
			assertNull( article.document );
			assertEquals( "Hibernate ORM", article.title );
			assertArrayEquals( V1, article.embedding );
		} );
	}

	@Test
	public void testPartialUpdateToNull(SessionFactoryScope scope) {
		// Setting a property to null is a partial update, which retains everything else
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			article.rating = null;
			article.document = null;
			article.title = "Weaviate \"DB\"";
			article.tags = new String[] { "a b", "ü" };
			article.embedding = V3;
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			assertEquals( "Weaviate \"DB\"", article.title );
			assertNull( article.rating );
			assertNull( article.document );
			assertArrayEquals( new String[] { "a b", "ü" }, article.tags );
			assertArrayEquals( V3, article.embedding );
			assertArrayEquals( new float[] { 3, 4 }, article.titleEmbedding );
			assertTrue( article.published );
			assertEquals( List.of( "Weaviate \"DB\"" ), titles( em.createSelectionQuery(
					"from Article a where a.rating is null", Article.class ).getResultList() ) );
			// A native update that only holds some fields
			final WeaviateUpdate update = new WeaviateUpdate( "Article" );
			final var record = update.addRecord();
			record.put( "#id", new WeaviateNumberValue( 2 ) );
			record.put( "tags", WeaviateJsonHelper.parseValue( "null" ) );
			record.put( "views", new WeaviateNumberValue( 7 ) );
			assertEquals( 1, em.createNativeMutationQuery( WeaviateJsonHelper.serializeDefinition( update ) ).executeUpdate() );
			// An object that does not exist is not affected
			record.put( "#id", new WeaviateNumberValue( 99 ) );
			assertEquals( 0, em.createNativeMutationQuery( WeaviateJsonHelper.serializeDefinition( update ) ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			assertNull( article.tags );
			assertEquals( 7L, article.views );
			assertEquals( "Weaviate \"DB\"", article.title );
			assertArrayEquals( V3, article.embedding );
			assertNull( em.find( Article.class, 99L ) );
		} );
	}

	@Test
	public void testNativeCompleteUpdate(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final WeaviateUpdate update = new WeaviateUpdate( "Article" );
			update.setComplete( true );
			final var record = update.addRecord();
			record.put( "#id", new WeaviateNumberValue( 2 ) );
			record.put( "title", new WeaviateStringValue( "Weaviate DB" ) );
			record.put( "published", WeaviateJsonHelper.parseValue( "true" ) );
			record.put( "rating", WeaviateJsonHelper.parseValue( "null" ) );
			record.put( "#vector:content_vector", WeaviateJsonHelper.parseValue( "[4,5,6]" ) );
			record.put( "#vector:title_vector", WeaviateJsonHelper.parseValue( "null" ) );
			assertEquals( 1, em.createNativeMutationQuery( WeaviateJsonHelper.serializeDefinition( update ) ).executeUpdate() );
			// An object that does not exist is not created
			record.put( "#id", new WeaviateNumberValue( 99 ) );
			assertEquals( 0, em.createNativeMutationQuery( WeaviateJsonHelper.serializeDefinition( update ) ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			assertEquals( "Weaviate DB", article.title );
			assertNull( article.rating );
			// The record is the whole object, so what it does not hold is removed
			assertNull( article.document );
			assertNull( article.titleEmbedding );
			assertNull( em.find( Article.class, 99L ) );
		} );
	}

	@Test
	public void testDuplicateId(SessionFactoryScope scope) {
		// The creation of a single object fails if the id exists
		final Exception exception = assertThrows( Exception.class, () -> scope.inStatelessTransaction(
				session -> session.insert( new Article( 1L, "Duplicate", 1, true, null, null, V1, null ) ) ) );
		assertTrue( rootCause( exception ).getMessage().contains( "already exists" ), exception.toString() );
		scope.inTransaction( em -> assertEquals( "Hibernate", em.find( Article.class, 1L ).title ) );
	}

	@Test
	public void testBatchWithAssignedIds(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		// With assigned ids, the objects of a JDBC batch are created one by one, so that an id that exists is detected
		final Exception exception = assertThrows( Exception.class, () -> scope.inStatelessTransaction( session -> {
			session.setJdbcBatchSize( 10 );
			session.insertMultiple( List.of(
					new Article( 10L, "New", 1, true, null, null, V1, null ),
					new Article( 1L, "Duplicate", 1, true, null, null, V1, null ),
					new Article( 11L, "Other", 1, true, null, null, V1, null )
			) );
		} ) );
		assertTrue( rootCause( exception ).getMessage().contains( "already exists" ), exception.toString() );
		assertTrue( inspector.getSqlQueries().stream().anyMatch( sql -> sql.contains( "\"mode\":\"INSERT\"" ) ),
				inspector.getSqlQueries().toString() );
		scope.inTransaction( em -> {
			assertEquals( "Hibernate", em.find( Article.class, 1L ).title );
			assertNotNull( em.find( Article.class, 10L ) );
			assertNull( em.find( Article.class, 11L ) );
		} );
		// Without a duplicate, the batch succeeds
		scope.inStatelessTransaction( session -> {
			session.setJdbcBatchSize( 10 );
			session.insertMultiple( List.of(
					new Article( 20L, "Twenty", 1, true, null, null, V1, null ),
					new Article( 21L, "Twenty-one", 1, true, null, null, V1, null )
			) );
		} );
		scope.inTransaction( em -> assertEquals( "Twenty-one", em.find( Article.class, 21L ).title ) );
	}

	@Test
	public void testBatchWithGeneratedIds(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		inspector.clear();
		// An object with a generated id can't exist, so the objects of a JDBC batch are created with a single request
		scope.inStatelessTransaction( session -> {
			session.setJdbcBatchSize( 10 );
			session.insertMultiple( List.of( new Note( "first" ), new Note( "second" ), new Note( "third" ) ) );
		} );
		assertTrue( inspector.getSqlQueries().stream().anyMatch( sql -> sql.contains( "\"mode\":\"UPSERT\"" ) ),
				inspector.getSqlQueries().toString() );
		scope.inTransaction( em -> {
			final List<Note> notes = em.createSelectionQuery( "from Note n order by n.text", Note.class ).getResultList();
			assertEquals( List.of( "first", "second", "third" ), notes.stream().map( note -> note.text ).toList() );
			assertNotNull( notes.get( 0 ).id );
		} );
	}

	@Test
	public void testInsertQuery(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( 2, em.createMutationQuery(
					"insert into Tag(id, name) values (:id1, 'one'), (:id2, 'two')" )
					.setParameter( "id1", new UUID( 1L, 1L ) ).setParameter( "id2", new UUID( 1L, 2L ) ).executeUpdate() );
			// An id that exists is detected, also if multiple objects are inserted
			final Exception exception = assertThrows( Exception.class, () -> em.createMutationQuery(
					"insert into Tag(id, name) values (:id1, 'three'), (:id2, 'duplicate')" )
					.setParameter( "id1", new UUID( 1L, 3L ) ).setParameter( "id2", new UUID( 1L, 2L ) ).executeUpdate() );
			assertTrue( rootCause( exception ).getMessage().contains( "already exists" ), exception.toString() );
			assertEquals( "two", em.find( Tag.class, new UUID( 1L, 2L ) ).name );
		} );
	}

	@Test
	public void testInsertOnConflict(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// An insert that updates on conflict is an upsert, which replaces the whole object
			assertEquals( 2, em.createMutationQuery(
					"insert into Article(id, title, published, embedding) values (2, 'Weaviate DB', true, :vec), (30, 'Thirty', false, :vec) "
							+ "on conflict(id) do update set title = excluded.title" )
					.setParameter( "vec", V2 ).executeUpdate() );
			// An insert that does nothing on conflict leaves an object that exists as it is, and does not count it
			assertEquals( 1, em.createMutationQuery(
					"insert into Article(id, title, published, embedding) values (1, 'Ignored', false, :vec), (31, 'Thirty-one', false, :vec) "
							+ "on conflict do nothing" )
					.setParameter( "vec", V2 ).executeUpdate() );
			assertEquals( 0, em.createMutationQuery(
					"insert into Article(id, title, published, embedding) values (1, 'Ignored', false, :vec) on conflict(id) do nothing" )
					.setParameter( "vec", V2 ).executeUpdate() );
			// The only conflict that Weaviate knows is that of the id
			assertThrows( Exception.class, () -> em.createMutationQuery(
					"insert into Article(id, title, published, embedding) values (1, 'Ignored', false, :vec) on conflict(title) do nothing" )
					.setParameter( "vec", V2 ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			assertEquals( "Weaviate DB", article.title );
			assertNull( article.rating );
			assertNull( article.titleEmbedding );
			assertEquals( "Thirty", em.find( Article.class, 30L ).title );
			final Article existing = em.find( Article.class, 1L );
			assertEquals( "Hibernate", existing.title );
			assertEquals( 5, existing.rating );
			assertArrayEquals( V1, existing.embedding );
			assertEquals( "Thirty-one", em.find( Article.class, 31L ).title );
		} );
	}

	@Test
	public void testGeneratorAllowingAssignedIds(SessionFactoryScope scope) {
		final var inspector = scope.getCollectingStatementInspector();
		final UUID id = UUID.randomUUID();
		scope.inStatelessTransaction( session -> session.insert( new Memo( id, "assigned" ) ) );
		inspector.clear();
		// The generator might not have generated the id, so an id that exists has to be detected, also in a JDBC batch
		final Exception exception = assertThrows( Exception.class, () -> scope.inStatelessTransaction( session -> {
			session.setJdbcBatchSize( 10 );
			session.insertMultiple( List.of( new Memo( null, "generated" ), new Memo( id, "duplicate" ) ) );
		} ) );
		assertTrue( rootCause( exception ).getMessage().contains( "already exists" ), exception.toString() );
		assertTrue( inspector.getSqlQueries().stream().anyMatch( sql -> sql.contains( "\"mode\":\"INSERT\"" ) ),
				inspector.getSqlQueries().toString() );
		scope.inTransaction( em -> {
			assertEquals( "assigned", em.find( Memo.class, id ).text );
			assertEquals( List.of( "assigned", "generated" ), em.createSelectionQuery(
					"select m.text from Memo m order by m.text", String.class ).getResultList() );
		} );
	}

	@Test
	public void testNativeAddModes(SessionFactoryScope scope) {
		final String records = "\"records\":[{\"#id\":1,\"title\":\"Other\",\"published\":true},"
				+ "{\"#id\":40,\"title\":\"Forty\",\"published\":true}]}";
		// Without a mode, an id that exists fails the statement
		final Exception exception = assertThrows( Exception.class, () -> scope.inTransaction( em -> em.createNativeMutationQuery(
				"{\"type\":\"ADD\",\"collection\":\"Article\"," + records ).executeUpdate() ) );
		assertTrue( rootCause( exception ).getMessage().contains( "already exists" ), exception.toString() );
		scope.inTransaction( em -> {
			assertEquals( 1, em.createNativeMutationQuery(
					"{\"type\":\"ADD\",\"mode\":\"INSERT_IF_ABSENT\",\"collection\":\"Article\"," + records ).executeUpdate() );
			assertEquals( "Hibernate", em.find( Article.class, 1L ).title );
			assertEquals( "Forty", em.find( Article.class, 40L ).title );
		} );
		scope.inTransaction( em -> {
			assertEquals( 2, em.createNativeMutationQuery(
					"{\"type\":\"ADD\",\"mode\":\"UPSERT\",\"collection\":\"Article\"," + records ).executeUpdate() );
			assertEquals( "Other", em.find( Article.class, 1L ).title );
		} );
	}

	@Test
	public void testNativeUpsert(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final WeaviateAdd upsert = new WeaviateAdd( "Article", WeaviateAdd.Mode.UPSERT );
			final var record = upsert.addRecord();
			record.put( "#id", new WeaviateNumberValue( 2 ) );
			record.put( "title", new WeaviateStringValue( "Weaviate DB" ) );
			record.put( "published", WeaviateJsonHelper.parseValue( "true" ) );
			// A named vector is addressed through a prefix, every other name is a property
			record.put( "#vector:content_vector", WeaviateJsonHelper.parseValue( "[4,5,6]" ) );
			assertEquals( 1, em.createNativeMutationQuery( WeaviateJsonHelper.serializeDefinition( upsert ) ).executeUpdate() );
		} );
		scope.inTransaction( em -> {
			final Article article = em.find( Article.class, 2L );
			assertEquals( "Weaviate DB", article.title );
			// An upsert replaces the whole object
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
	public void testIntegerId(SessionFactoryScope scope) {
		// An integer id is represented by the lower 64 bits of the UUID of an object, so any long is supported
		scope.inTransaction( em -> {
			em.persist( new Article( -1L, "Negative", 1, true, null, null, V1, null ) );
			em.persist( new Article( Long.MIN_VALUE, "Minimum", 1, true, null, null, V1, null ) );
			em.persist( new Article( Long.MAX_VALUE, "Maximum", 1, true, null, null, V1, null ) );
		} );
		scope.inTransaction( em -> {
			assertEquals( "Negative", em.find( Article.class, -1L ).title );
			assertEquals( "Maximum", em.find( Article.class, Long.MAX_VALUE ).title );
			// The order of the ids is the order of the integers, also for negative ones
			assertEquals( List.of( "Minimum", "Negative", "Hibernate", "Weaviate", "Draft", "Maximum" ), titles( em.createSelectionQuery(
					"from Article a order by a.id", Article.class ).getResultList() ) );
			assertEquals( List.of( "Minimum", "Negative", "Hibernate", "Weaviate", "Draft", "Maximum" ), titles( em.createSelectionQuery(
					"from Article a", Article.class ).getResultList() ) );
			assertEquals( List.of( "Minimum", "Negative" ), titles( em.createSelectionQuery(
					"from Article a where a.id < 0 order by a.id", Article.class ).getResultList() ) );
			assertEquals( List.of( "Negative", "Hibernate" ), titles( em.createSelectionQuery(
					"from Article a where a.id between -1 and 1 order by a.id", Article.class ).getResultList() ) );
			assertEquals( List.of( Long.MAX_VALUE ), em.createSelectionQuery(
					"select a.id from Article a where a.title = 'Maximum'", Long.class ).getResultList() );
			assertEquals( List.of( "Hibernate", "Draft" ), titles( em.createSelectionQuery(
					"from Article a where a.id in (1, 3) order by a.id", Article.class ).getResultList() ) );
			assertEquals( List.of( "Weaviate", "Draft" ), titles( em.createSelectionQuery(
					"from Article a where a.id <> 1 and a.id < 10 and a.id > 0 order by a.id", Article.class ).getResultList() ) );
		} );
	}

	@Test
	public void testLargeInteger(SessionFactoryScope scope) {
		// Weaviate transfers an integer as 64-bit float, so an integer that would be rounded is rejected
		final Exception exception = assertThrows( Exception.class, () -> scope.inTransaction( em -> {
			em.createMutationQuery( "update Article a set a.views = :views where a.id = 1" )
					.setParameter( "views", ( 1L << 53 ) + 1 ).executeUpdate();
		} ) );
		assertTrue( rootCause( exception ).getMessage().contains( "exactly" ), exception.toString() );
		scope.inTransaction( em -> {
			assertEquals( 1, em.createMutationQuery( "update Article a set a.views = :views where a.id = 1" )
					.setParameter( "views", 1L << 53 ).executeUpdate() );
			assertEquals( 1L << 53, em.find( Article.class, 1L ).views );
		} );
	}

	@Test
	public void testPaging(SessionFactoryScope scope) {
		// More objects than the driver fetches at once
		scope.inTransaction( em -> {
			for ( int i = 0; i < 1200; i++ ) {
				em.persist( new Tag( new UUID( 7L, i ), "tag" + ( i % 2 ) ) );
			}
		} );
		scope.inTransaction( em -> {
			assertEquals( 1200, em.createSelectionQuery( "from Tag t", Tag.class ).getResultList().size() );
			assertEquals( 600, em.createSelectionQuery( "from Tag t where t.name = 'tag1'", Tag.class ).getResultList().size() );
			assertEquals( 550, em.createSelectionQuery( "from Tag t where t.name = 'tag1'", Tag.class )
					.setFirstResult( 50 ).getResultList().size() );
			assertEquals( 700, em.createSelectionQuery( "from Tag t order by t.name", Tag.class )
					.setFirstResult( 100 ).setMaxResults( 700 ).getResultList().size() );
			assertEquals( 1200L, em.createSelectionQuery( "select count(*) from Tag t", Long.class ).getSingleResult() );
			assertEquals( 600, em.createMutationQuery( "update Tag t set t.name = 'odd' where t.name = 'tag1'" ).executeUpdate() );
			assertEquals( 1200, em.createMutationQuery( "delete from Tag t" ).executeUpdate() );
		} );
	}

	private static List<String> titles(List<Article> articles) {
		return articles.stream().map( article -> article.title ).toList();
	}

	@Entity(name = "Article")
	@Table(name = "Article", indexes = {
			// The index speeds up range conditions on the column
			@Index(name = "article_rating", columnList = "rating"),
			@Index(name = "article_title_vector", columnList = "title_vector", options = "metric=l2")
	})
	public static class Article {

		@Id
		Long id;
		String title;
		Integer rating;
		Long views;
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

	public static class AssignableUuidGenerator implements org.hibernate.generator.BeforeExecutionGenerator {

		@Override
		public Object generate(
				org.hibernate.engine.spi.SharedSessionContractImplementor session,
				Object owner,
				Object currentValue,
				org.hibernate.generator.EventType eventType) {
			return currentValue != null ? currentValue : UUID.randomUUID();
		}

		@Override
		public java.util.EnumSet<org.hibernate.generator.EventType> getEventTypes() {
			return org.hibernate.generator.EventTypeSets.INSERT_ONLY;
		}

		@Override
		public boolean allowAssignedIdentifiers() {
			return true;
		}
	}

	@org.hibernate.annotations.IdGeneratorType(AssignableUuidGenerator.class)
	@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
	@java.lang.annotation.Target(java.lang.annotation.ElementType.FIELD)
	public @interface AssignableUuid {
	}

	@Entity(name = "Memo")
	@Table(name = "Memo")
	public static class Memo {

		@Id
		@AssignableUuid
		UUID id;
		String text;

		public Memo() {
		}

		public Memo(UUID id, String text) {
			this.id = id;
			this.text = text;
		}
	}

	@Entity(name = "Note")
	@Table(name = "Note")
	public static class Note {

		@Id
		@GeneratedValue
		UUID id;
		String text;

		public Note() {
		}

		public Note(String text) {
			this.text = text;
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
