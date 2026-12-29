/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.vector.test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.nosql.testing.EventualConsistentTestHelper;
import org.hibernate.nosql.testing.IndexAdditionalMappingContributor;
import org.hibernate.nosql.testing.VectorDialectFeatureChecks;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.qdrant.QdrantSettings;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.SqlTypes;
import org.hibernate.vector.internal.VectorHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.hibernate.nosql.testing.VectorTestHelper.cosineDistance;
import static org.hibernate.nosql.testing.VectorTestHelper.euclideanNormalize;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = {
		Float16VectorTest.IpVectorEntity.class,
		Float16VectorTest.CosineVectorEntity.class,
		Float16VectorTest.L1VectorEntity.class,
		Float16VectorTest.L2VectorEntity.class
})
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
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFloat16VectorType.class)
public class Float16VectorTest extends FloatVectorTest {

	@BeforeEach
	@Override
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new IpVectorEntity( 1L, V1 ) );
			em.persist( new CosineVectorEntity( 1L, V1 ) );
			em.persist( new L1VectorEntity( 1L, V1 ) );
			em.persist( new L2VectorEntity( 1L, V1 ) );
			em.persist( new IpVectorEntity( 2L, V2 ) );
			em.persist( new CosineVectorEntity( 2L, V2 ) );
			em.persist( new L1VectorEntity( 2L, V2 ) );
			em.persist( new L2VectorEntity( 2L, V2 ) );
		} );
		EventualConsistentTestHelper.awaitExisting( scope, IpVectorEntity.class, 1L );
		EventualConsistentTestHelper.awaitExisting( scope, CosineVectorEntity.class, 1L );
		EventualConsistentTestHelper.awaitExisting( scope, L1VectorEntity.class, 1L );
		EventualConsistentTestHelper.awaitExisting( scope, L2VectorEntity.class, 1L );
		EventualConsistentTestHelper.awaitExisting( scope, IpVectorEntity.class, 2L );
		EventualConsistentTestHelper.awaitExisting( scope, CosineVectorEntity.class, 2L );
		EventualConsistentTestHelper.awaitExisting( scope, L1VectorEntity.class, 2L );
		EventualConsistentTestHelper.awaitExisting( scope, L2VectorEntity.class, 2L );
	}

	@Test
	@Override
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsCosineDistance.class)
	public void testCosineDistance(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final float[] vector = new float[] { 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery(
							"select e.id, cosine_distance(e.embedding, :vec) from CosineVectorEntity e order by 2",
							Tuple.class
					)
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 2L, results.get( 0 ).get( 0 ) );
			// Stores like Qdrant normalize vectors for the cosine metric, and the normalized values
			// are not exactly representable with half precision, so allow for that rounding error
			assertEquals( cosineDistance( V2, vector ), results.get( 0 ).get( 1, double.class ), 0.001D );
			assertEquals( 1L, results.get( 1 ).get( 0 ) );
			assertEquals( cosineDistance( V1, vector ), results.get( 1 ).get( 1, double.class ), 0.001D );
		} );
	}

	@Test
	@Override
	public void testRead(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertArrayEquals( new float[]{ 1, 2, 3 }, em.find( IpVectorEntity.class, 1L ).getEmbedding() );
			assertArrayEquals( new float[]{ 1, 2, 3 }, em.find( CosineVectorEntity.class, 1L ).getEmbedding() );
			assertArrayEquals( new float[]{ 1, 2, 3 }, em.find( L1VectorEntity.class, 1L ).getEmbedding() );
			assertArrayEquals( new float[]{ 1, 2, 3 }, em.find( L2VectorEntity.class, 1L ).getEmbedding() );

			assertArrayEquals( new float[]{ 4, 5, 6 }, em.find( IpVectorEntity.class, 2L ).getEmbedding() );
			assertArrayEquals( new float[]{ 4, 5, 6 }, em.find( CosineVectorEntity.class, 2L ).getEmbedding() );
			assertArrayEquals( new float[]{ 4, 5, 6 }, em.find( L1VectorEntity.class, 2L ).getEmbedding() );
			assertArrayEquals( new float[]{ 4, 5, 6 }, em.find( L2VectorEntity.class, 2L ).getEmbedding() );
		} );
	}

	@Test
	@Override
	@RequiresDialectFeature(feature = VectorDialectFeatureChecks.SupportsExpressionsInSelectClause.class)
	public void testCast(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Tuple vector = em.createSelectionQuery( "select cast(e.embedding as string), cast('[1, 1, 1]' as float16_vector(3)) from IpVectorEntity e where e.id = 1", Tuple.class )
					.getSingleResult();
			assertArrayEquals( new float[]{ 1, 2, 3 }, VectorHelper.parseFloatVector( vector.get( 0, String.class ) ) );
			assertArrayEquals( new float[]{ 1, 1, 1 }, vector.get( 1, float[].class ) );
		} );
	}

	// Due to lower precision (float16/half-precision floating-point) type usage,
	// we have to give a higher allowed delta since we can't easily calculate with the same precision in Java yet
	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsL2Normalize.class)
	@Override
	public void testL2Normalize(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<Tuple> results = em.createSelectionQuery(
							"select e.id, l2_normalize(e.embedding) from IpVectorEntity e order by e.id",
							Tuple.class
					)
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertArrayEquals( euclideanNormalize( V1 ), results.get( 0 ).get( 1, float[].class ), 0.0002f );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertArrayEquals( euclideanNormalize( V2 ), results.get( 1 ).get( 1, float[].class ), 0.0002f );
		} );
	}

	@MappedSuperclass
	public static abstract class AbstractVectorEntity {

		@Id
		private Long id;

		@Column( name = "embedding", nullable = false )
		@JdbcTypeCode(SqlTypes.VECTOR_FLOAT16)
		@Array(length = 3)
		private float[] embedding;

		public AbstractVectorEntity() {
		}

		public AbstractVectorEntity(Long id, float[] embedding) {
			this.id = id;
			this.embedding = embedding;
		}

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public float[] getEmbedding() {
			return embedding;
		}

		public void setEmbedding(float[] embedding) {
			this.embedding = embedding;
		}
	}

	@Entity( name = "IpVectorEntity" )
	@Table( name = "ipvectorentity" )
	public static class IpVectorEntity extends AbstractVectorEntity {

		public IpVectorEntity() {
		}

		public IpVectorEntity(Long id, float[] embedding) {
			super( id, embedding );
		}
	}

	@Entity( name = "CosineVectorEntity" )
	@Table( name = "cosinevectorentity" )
	public static class CosineVectorEntity extends AbstractVectorEntity {

		public CosineVectorEntity() {
		}

		public CosineVectorEntity(Long id, float[] embedding) {
			super( id, embedding );
		}
	}

	@Entity( name = "L1VectorEntity" )
	@Table( name = "l1vectorentity" )
	public static class L1VectorEntity extends AbstractVectorEntity {

		public L1VectorEntity() {
		}

		public L1VectorEntity(Long id, float[] embedding) {
			super( id, embedding );
		}
	}

	@Entity( name = "L2VectorEntity" )
	@Table( name = "l2vectorentity" )
	public static class L2VectorEntity extends AbstractVectorEntity {

		public L2VectorEntity() {
		}

		public L2VectorEntity(Long id, float[] embedding) {
			super( id, embedding );
		}
	}
}
