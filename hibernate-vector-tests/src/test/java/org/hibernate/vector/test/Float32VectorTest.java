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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

@DomainModel(annotatedClasses = {
		Float32VectorTest.IpVectorEntity.class,
		Float32VectorTest.CosineVectorEntity.class,
		Float32VectorTest.L1VectorEntity.class,
		Float32VectorTest.L2VectorEntity.class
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
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFloatVectorType.class)
public class Float32VectorTest extends FloatVectorTest {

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
	public void testRead(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertArrayEquals( new float[]{ 1, 2, 3 }, em.find( IpVectorEntity.class, 1L ).getEmbedding() );
			// Stores like Chroma normalize vectors for the cosine metric, which is also the default metric,
			// so allow for a rounding error
			assertArrayEquals( new float[]{ 1, 2, 3 }, em.find( CosineVectorEntity.class, 1L ).getEmbedding(), 0.000001f );
			assertArrayEquals( new float[]{ 1, 2, 3 }, em.find( L1VectorEntity.class, 1L ).getEmbedding(), 0.000001f );
			assertArrayEquals( new float[]{ 1, 2, 3 }, em.find( L2VectorEntity.class, 1L ).getEmbedding() );

			assertArrayEquals( new float[]{ 4, 5, 6 }, em.find( IpVectorEntity.class, 2L ).getEmbedding() );
			assertArrayEquals( new float[]{ 4, 5, 6 }, em.find( CosineVectorEntity.class, 2L ).getEmbedding(), 0.000001f );
			assertArrayEquals( new float[]{ 4, 5, 6 }, em.find( L1VectorEntity.class, 2L ).getEmbedding(), 0.000001f );
			assertArrayEquals( new float[]{ 4, 5, 6 }, em.find( L2VectorEntity.class, 2L ).getEmbedding() );
		} );
	}

	@Test
	@Override
	@RequiresDialectFeature(feature = VectorDialectFeatureChecks.SupportsExpressionsInSelectClause.class)
	public void testCast(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Tuple vector = em.createSelectionQuery( "select cast(e.embedding as string), cast('[1, 1, 1]' as float_vector(3)) from IpVectorEntity e where e.id = 1", Tuple.class )
					.getSingleResult();
			assertArrayEquals( new float[]{ 1, 2, 3 }, VectorHelper.parseFloatVector( vector.get( 0, String.class ) ) );
			assertArrayEquals( new float[]{ 1, 1, 1 }, vector.get( 1, float[].class ) );
		} );
	}

	@MappedSuperclass
	public static abstract class AbstractVectorEntity {

		@Id
		private Long id;

		@Column( name = "embedding", nullable = false )
		@JdbcTypeCode(SqlTypes.VECTOR_FLOAT32)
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
