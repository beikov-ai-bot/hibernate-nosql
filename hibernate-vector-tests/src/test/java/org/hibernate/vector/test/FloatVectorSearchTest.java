/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.vector.test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import org.hibernate.Length;
import org.hibernate.Session;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.PostgresPlusDialect;
import org.hibernate.nosql.testing.BasicDialectFeatureChecks;
import org.hibernate.nosql.testing.EventualConsistentTestHelper;
import org.hibernate.nosql.testing.IndexAdditionalMappingContributor;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.qdrant.QdrantSettings;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.hibernate.nosql.testing.VectorTestHelper.cosineDistance;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests the combination of a vector search with restrictions and limits, also known as hybrid search.
 */
@DomainModel(annotatedClasses = FloatVectorSearchTest.CosineVectorEntity.class)
@ServiceRegistry(settings = {
		// Qdrant normalizes the vectors that use the cosine metric, so let it retain the original data
		@Setting(name = QdrantSettings.RETAIN_ORIGINAL_VECTORS, value = "true")
})
@SessionFactory
@BootstrapServiceRegistry(
		javaServices = @BootstrapServiceRegistry.JavaService(
				role = AdditionalMappingContributor.class,
				impl = IndexAdditionalMappingContributor.class
		)
)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsVectorType.class)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsCosineDistance.class)
@SkipForDialect(dialectClass = PostgresPlusDialect.class, reason = "Test database does not have the extension enabled")
@SkipForDialect(dialectClass = MySQLDialect.class, reason = "Only MySQL HeatWave supports this function")
public class FloatVectorSearchTest {

	private static final float[] V1 = new float[] { 1, 2, 3 };
	private static final float[] V2 = new float[] { 4, 5, 6 };
	private static final float[] V3 = new float[] { -1, 0, 2 };
	// The cosine distances to the query vector are about 0.07 for V1, 0.01 for V2 and 0.74 for V3
	private static final float[] QUERY = new float[] { 1, 1, 1 };
	private static final String SELECT = "select e.title, cosine_distance(e.embedding, :vec) from CosineVectorEntity e ";
	private static final String ORDER_BY_DISTANCE = " order by 2";

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new CosineVectorEntity( 1L, "Hibernate", 5,
					"Hibernate is an object relational mapper for Java", V1 ) );
			em.persist( new CosineVectorEntity( 2L, "Chroma", 3,
					"Chroma is a vector store for embeddings", V2 ) );
			em.persist( new CosineVectorEntity( 3L, "Draft", 1, "Nothing to see here", V3 ) );
		} );
		EventualConsistentTestHelper.awaitExisting( scope, CosineVectorEntity.class, 1L );
		EventualConsistentTestHelper.awaitExisting( scope, CosineVectorEntity.class, 2L );
		EventualConsistentTestHelper.awaitExisting( scope, CosineVectorEntity.class, 3L );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testOrder(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<Tuple> results = em.createSelectionQuery( SELECT + ORDER_BY_DISTANCE, Tuple.class )
					.setParameter( "vec", QUERY ).getResultList();
			assertEquals( List.of( "Chroma", "Hibernate", "Draft" ), titles( results ) );
			assertEquals( cosineDistance( V2, QUERY ), results.get( 0 ).get( 1, Double.class ), 0.00001D );
			assertEquals( cosineDistance( V1, QUERY ), results.get( 1 ).get( 1, Double.class ), 0.00001D );
			assertEquals( cosineDistance( V3, QUERY ), results.get( 2 ).get( 1, Double.class ), 0.00001D );
		} );
	}

	@Test
	public void testOrderWithoutSelectingDistance(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<CosineVectorEntity> results = em.createSelectionQuery(
					"from CosineVectorEntity e where e.rating <> 3 order by cosine_distance(e.embedding, :vec)",
					CosineVectorEntity.class
			).setParameter( "vec", QUERY ).getResultList();
			assertEquals( List.of( "Hibernate", "Draft" ), results.stream().map( entity -> entity.title ).toList() );
		} );
	}

	@Test
	public void testLimit(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Chroma" ), titles( em.createSelectionQuery(
					SELECT + ORDER_BY_DISTANCE, Tuple.class )
					.setParameter( "vec", QUERY ).setMaxResults( 1 ).getResultList() ) );
			assertEquals( List.of( "Hibernate", "Draft" ), titles( em.createSelectionQuery(
					SELECT + ORDER_BY_DISTANCE, Tuple.class )
					.setParameter( "vec", QUERY ).setFirstResult( 1 ).setMaxResults( 2 ).getResultList() ) );
			// The limit applies after the filter
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					SELECT + "where e.rating <> 3" + ORDER_BY_DISTANCE, Tuple.class )
					.setParameter( "vec", QUERY ).setMaxResults( 1 ).getResultList() ) );
		} );
	}

	@Test
	public void testFilter(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate", "Draft" ), titles( em, "where e.rating <> 3" ) );
			assertEquals( List.of( "Hibernate" ), titles( em.createSelectionQuery(
					SELECT + "where e.rating > :rating and e.title <> 'Chroma'" + ORDER_BY_DISTANCE,
					Tuple.class
			).setParameter( "vec", QUERY ).setParameter( "rating", 2 ).getResultList() ) );
		} );
	}

	@Test
	public void testIdFilter(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Chroma", "Draft" ), titles( em, "where e.id in (2, 3)" ) );
			assertEquals( List.of( "Hibernate" ), titles( em, "where e.id = 1" ) );
		} );
	}

	@Test
	public void testNullFilter(SessionFactoryScope scope) {
		scope.inTransaction( em -> em.persist( new CosineVectorEntity( 4L, "Unrated", null, null, V1 ) ) );
		EventualConsistentTestHelper.awaitExisting( scope, CosineVectorEntity.class, 4L );
		scope.inTransaction( em -> {
			assertEquals( List.of( "Unrated" ), titles( em, "where e.rating is null" ) );
			assertEquals( List.of( "Chroma", "Hibernate", "Draft" ), titles( em, "where e.rating is not null" ) );
			assertEquals( List.of( "Chroma", "Draft" ), titles( em, "where e.rating <> 5" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsLike.class)
	public void testPatternFilter(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Hibernate" ), titles( em, "where e.document like '%Java%'" ) );
			assertEquals( List.of( "Chroma", "Hibernate" ), titles( em, "where e.document like '% is %'" ) );
			assertEquals( List.of( "Hibernate" ), titles( em, "where e.document like '% is %' and e.rating > 3" ) );
		} );
	}

	@Test
	public void testDistanceRestriction(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Chroma", "Hibernate" ),
					titles( em, "where cosine_distance(e.embedding, :vec) < 0.5" ) );
			assertEquals( List.of( "Draft" ), titles( em, "where cosine_distance(e.embedding, :vec) > 0.5" ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = BasicDialectFeatureChecks.SupportsLike.class)
	public void testDistanceRestrictionWithPatternFilter(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// Combined with a pattern and another restriction
			final List<Tuple> results = em.createSelectionQuery(
					SELECT + "where e.document like '% is %' and e.rating >= 3 and cosine_distance(e.embedding, :vec) < 0.05"
							+ ORDER_BY_DISTANCE,
					Tuple.class
			).setParameter( "vec", QUERY ).getResultList();
			assertEquals( 1, results.size() );
			assertEquals( "Chroma", results.get( 0 ).get( 0 ) );
			assertEquals( cosineDistance( V2, QUERY ), results.get( 0 ).get( 1, Double.class ), 0.00001D );
		} );
	}

	@Test
	public void testDistanceRestrictionParameter(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( "Draft" ), titles( em.createSelectionQuery(
					SELECT + "where cosine_distance(e.embedding, :vec) > :distance" + ORDER_BY_DISTANCE,
					Tuple.class
			).setParameter( "vec", QUERY ).setParameter( "distance", 0.5D ).setMaxResults( 5 ).getResultList() ) );
			assertEquals( List.of( "Chroma", "Hibernate" ), titles( em.createSelectionQuery(
					SELECT + "where cosine_distance(e.embedding, :vec) <= :distance" + ORDER_BY_DISTANCE,
					Tuple.class
			).setParameter( "vec", QUERY ).setParameter( "distance", 0.5D ).getResultList() ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsUpsertOrMerge.class)
	public void testUpsert(SessionFactoryScope scope) {
		scope.inStatelessTransaction( session -> {
			// Creates a record
			session.upsert( new CosineVectorEntity( 5L, "Upserted", 4, "A new entity", V2 ) );
			// Updates an existing record
			session.upsert( new CosineVectorEntity( 1L, "Hibernate ORM", 5, "Updated", V3 ) );
		} );
		EventualConsistentTestHelper.awaitExisting( scope, CosineVectorEntity.class, 5L );
		scope.inTransaction( em -> {
			final CosineVectorEntity created = em.find( CosineVectorEntity.class, 5L );
			assertEquals( "Upserted", created.title );
			assertArrayEquals( V2, created.embedding, 0.000001f );

			final CosineVectorEntity updated = em.find( CosineVectorEntity.class, 1L );
			assertEquals( "Hibernate ORM", updated.title );
			assertEquals( "Updated", updated.document );
			assertArrayEquals( V3, updated.embedding, 0.000001f );

			// The search uses the new embeddings
			assertEquals( List.of( "Chroma", "Upserted" ),
					titles( em, "" ).subList( 0, 2 ).stream().sorted().toList() );
		} );
	}

	private static List<String> titles(Session session, String whereClause) {
		return titles( session.createSelectionQuery( SELECT + whereClause + ORDER_BY_DISTANCE, Tuple.class )
				.setParameter( "vec", QUERY ).getResultList() );
	}

	private static List<String> titles(List<Tuple> tuples) {
		return tuples.stream().map( tuple -> tuple.get( 0, String.class ) ).toList();
	}

	@Entity(name = "CosineVectorEntity")
	@Table(name = "cosinevectorentity")
	public static class CosineVectorEntity {

		@Id
		Long id;
		String title;
		Integer rating;
		// Document stores treat a long text column as the text content of a record
		@Column(name = "document", length = Length.LONG)
		String document;
		@Column(name = "embedding", nullable = false)
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;

		public CosineVectorEntity() {
		}

		public CosineVectorEntity(Long id, String title, Integer rating, String document, float[] embedding) {
			this.id = id;
			this.title = title;
			this.rating = rating;
			this.document = document;
			this.embedding = embedding;
		}
	}
}
