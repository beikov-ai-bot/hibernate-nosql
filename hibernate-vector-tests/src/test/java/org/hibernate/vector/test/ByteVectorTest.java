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
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.SqlTypes;
import org.hibernate.vector.internal.VectorHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.hibernate.nosql.testing.VectorTestHelper.cosineDistance;
import static org.hibernate.nosql.testing.VectorTestHelper.euclideanDistance;
import static org.hibernate.nosql.testing.VectorTestHelper.euclideanNorm;
import static org.hibernate.nosql.testing.VectorTestHelper.euclideanSquaredDistance;
import static org.hibernate.nosql.testing.VectorTestHelper.innerProduct;
import static org.hibernate.nosql.testing.VectorTestHelper.taxicabDistance;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = {
		ByteVectorTest.IpVectorEntity.class,
		ByteVectorTest.CosineVectorEntity.class,
		ByteVectorTest.L1VectorEntity.class,
		ByteVectorTest.L2VectorEntity.class
})
@SessionFactory
@BootstrapServiceRegistry(
		javaServices = @BootstrapServiceRegistry.JavaService(
				role = AdditionalMappingContributor.class,
				impl = IndexAdditionalMappingContributor.class
		)
)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsByteVectorType.class)
public class ByteVectorTest {

	private static final byte[] V1 = new byte[]{ 1, 2, 3 };
	private static final byte[] V2 = new byte[]{ 4, 5, 6 };

	@BeforeEach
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

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testRead(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertArrayEquals( new byte[]{ 1, 2, 3 }, em.find( IpVectorEntity.class, 1L ).getEmbedding() );
			assertArrayEquals( new byte[]{ 1, 2, 3 }, em.find( CosineVectorEntity.class, 1L ).getEmbedding() );
			assertArrayEquals( new byte[]{ 1, 2, 3 }, em.find( L1VectorEntity.class, 1L ).getEmbedding() );
			assertArrayEquals( new byte[]{ 1, 2, 3 }, em.find( L2VectorEntity.class, 1L ).getEmbedding() );

			assertArrayEquals( new byte[]{ 4, 5, 6 }, em.find( IpVectorEntity.class, 2L ).getEmbedding() );
			assertArrayEquals( new byte[]{ 4, 5, 6 }, em.find( CosineVectorEntity.class, 2L ).getEmbedding() );
			assertArrayEquals( new byte[]{ 4, 5, 6 }, em.find( L1VectorEntity.class, 2L ).getEmbedding() );
			assertArrayEquals( new byte[]{ 4, 5, 6 }, em.find( L2VectorEntity.class, 2L ).getEmbedding() );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = VectorDialectFeatureChecks.SupportsExpressionsInSelectClause.class)
	public void testCast(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final Tuple vector = em.createSelectionQuery( "select cast(e.embedding as string), cast('[1, 1, 1]' as byte_vector(3)) from IpVectorEntity e where e.id = 1", Tuple.class )
					.getSingleResult();
			assertArrayEquals( new byte[]{ 1, 2, 3 }, VectorHelper.parseByteVector( vector.get( 0, String.class ) ) );
			assertArrayEquals( new byte[]{ 1, 1, 1 }, vector.get( 1, byte[].class ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsCosineDistance.class)
	public void testCosineDistance(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final byte[] vector = new byte[]{ 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery( "select e.id, cosine_distance(e.embedding, :vec) from CosineVectorEntity e order by 2", Tuple.class )
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 2L, results.get( 0 ).get( 0 ) );
			assertEquals( cosineDistance( V2, vector ), results.get( 0 ).get( 1, double.class ), 0.0000001D );
			assertEquals( 1L, results.get( 1 ).get( 0 ) );
			assertEquals( cosineDistance( V1, vector ), results.get( 1 ).get( 1, double.class ), 0.0000001D );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEuclideanSquaredDistance.class)
	public void testEuclideanDistance(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final byte[] vector = new byte[]{ 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery( "select e.id, euclidean_distance(e.embedding, :vec) from L2VectorEntity e order by 2", Tuple.class )
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( euclideanDistance( V1, vector ), results.get( 0 ).get( 1, double.class ), 0.000001D );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( euclideanDistance( V2, vector ), results.get( 1 ).get( 1, double.class ), 0.000001D );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEuclideanDistance.class)
	public void testEuclideanSquaredDistance(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final byte[] vector = new byte[]{ 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery( "select e.id, euclidean_squared_distance(e.embedding, :vec) from L2VectorEntity e order by 2", Tuple.class )
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( euclideanSquaredDistance( V1, vector ), results.get( 0 ).get( 1, double.class ), 0.000001D );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( euclideanSquaredDistance( V2, vector ), results.get( 1 ).get( 1, double.class ), 0.000001D );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsTaxicabDistance.class)
	public void testTaxicabDistance(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final byte[] vector = new byte[]{ 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery( "select e.id, taxicab_distance(e.embedding, :vec) from L1VectorEntity e order by 2", Tuple.class )
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( taxicabDistance( V1, vector ), results.get( 0 ).get( 1, double.class ), 0D );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( taxicabDistance( V2, vector ), results.get( 1 ).get( 1, double.class ), 0D );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsInnerProduct.class)
	public void testInnerProduct(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final byte[] vector = new byte[]{ 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery( "select e.id, inner_product(e.embedding, :vec) from IpVectorEntity e order by 2 desc", Tuple.class )
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 2L, results.get( 0 ).get( 0 ) );
			assertEquals( innerProduct( V2, vector ), results.get( 0 ).get( 1, double.class ), 0D );
			assertEquals( 1L, results.get( 1 ).get( 0 ) );
			assertEquals( innerProduct( V1, vector ), results.get( 1 ).get( 1, double.class ), 0D );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsInnerProduct.class)
	public void testNegativeInnerProduct(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final byte[] vector = new byte[]{ 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery( "select e.id, negative_inner_product(e.embedding, :vec) from IpVectorEntity e order by 2 asc", Tuple.class )
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 2L, results.get( 0 ).get( 0 ) );
			assertEquals( innerProduct( V2, vector ) * -1, results.get( 0 ).get( 1, double.class ), 0D );
			assertEquals( 1L, results.get( 1 ).get( 0 ) );
			assertEquals( innerProduct( V1, vector ) * -1, results.get( 1 ).get( 1, double.class ), 0D );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsVectorDims.class)
	public void testVectorDims(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<Tuple> results = em.createSelectionQuery( "select e.id, vector_dims(e.embedding) from IpVectorEntity e order by e.id", Tuple.class )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( V1.length, results.get( 0 ).get( 1 ) );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( V2.length, results.get( 1 ).get( 1 ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsVectorNorm.class)
	public void testVectorNorm(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<Tuple> results = em.createSelectionQuery( "select e.id, vector_norm(e.embedding) from IpVectorEntity e order by e.id", Tuple.class )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( euclideanNorm( V1 ), results.get( 0 ).get( 1, double.class ), 0.0000002D );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( euclideanNorm( V2 ), results.get( 1 ).get( 1, double.class ), 0.0000002D );
		} );
	}

	@MappedSuperclass
	public static abstract class AbstractVectorEntity {

		@Id
		private Long id;

		@Column( name = "embedding", nullable = false )
		@JdbcTypeCode(SqlTypes.VECTOR_INT8)
		@Array(length = 3)
		private byte[] embedding;

		public AbstractVectorEntity() {
		}

		public AbstractVectorEntity(Long id, byte[] embedding) {
			this.id = id;
			this.embedding = embedding;
		}

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public byte[] getEmbedding() {
			return embedding;
		}

		public void setEmbedding(byte[] embedding) {
			this.embedding = embedding;
		}
	}

	@Entity( name = "IpVectorEntity" )
	@Table( name = "ipvectorentity" )
	public static class IpVectorEntity extends AbstractVectorEntity {

		public IpVectorEntity() {
		}

		public IpVectorEntity(Long id, byte[] embedding) {
			super( id, embedding );
		}
	}

	@Entity( name = "CosineVectorEntity" )
	@Table( name = "cosinevectorentity" )
	public static class CosineVectorEntity extends AbstractVectorEntity {

		public CosineVectorEntity() {
		}

		public CosineVectorEntity(Long id, byte[] embedding) {
			super( id, embedding );
		}
	}

	@Entity( name = "L1VectorEntity" )
	@Table( name = "l1vectorentity" )
	public static class L1VectorEntity extends AbstractVectorEntity {

		public L1VectorEntity() {
		}

		public L1VectorEntity(Long id, byte[] embedding) {
			super( id, embedding );
		}
	}

	@Entity( name = "L2VectorEntity" )
	@Table( name = "l2vectorentity" )
	public static class L2VectorEntity extends AbstractVectorEntity {

		public L2VectorEntity() {
		}

		public L2VectorEntity(Long id, byte[] embedding) {
			super( id, embedding );
		}
	}
}
