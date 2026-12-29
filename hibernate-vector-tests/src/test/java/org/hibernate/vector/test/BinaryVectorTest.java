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
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.PostgresPlusDialect;
import org.hibernate.nosql.testing.EventualConsistentTestHelper;
import org.hibernate.nosql.testing.IndexAdditionalMappingContributor;
import org.hibernate.nosql.testing.VectorDialectFeatureChecks;
import org.hibernate.nosql.testing.VectorTestHelper;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.hibernate.nosql.testing.VectorTestHelper.euclideanNormBinary;
import static org.hibernate.nosql.testing.VectorTestHelper.hammingDistanceBinary;
import static org.hibernate.nosql.testing.VectorTestHelper.jaccardDistanceBinary;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = {
		BinaryVectorTest.HammingVectorEntity.class,
		BinaryVectorTest.JaccardVectorEntity.class
})
@SessionFactory
@BootstrapServiceRegistry(
		javaServices = @BootstrapServiceRegistry.JavaService(
				role = AdditionalMappingContributor.class,
				impl = IndexAdditionalMappingContributor.class
		)
)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsBinaryVectorType.class)
@SkipForDialect(dialectClass = PostgresPlusDialect.class, reason = "Test database does not have the extension enabled")
public class BinaryVectorTest {

	private static final byte[] V1 = new byte[]{ 1, 2, 3 };
	private static final byte[] V2 = new byte[]{ 4, 5, 6 };

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new HammingVectorEntity( 1L, V1 ) );
			em.persist( new JaccardVectorEntity( 1L, V1 ) );
			em.persist( new HammingVectorEntity( 2L, V2 ) );
			em.persist( new JaccardVectorEntity( 2L, V2 ) );
		} );
		EventualConsistentTestHelper.awaitExisting( scope, HammingVectorEntity.class, 1L );
		EventualConsistentTestHelper.awaitExisting( scope, JaccardVectorEntity.class, 1L );
		EventualConsistentTestHelper.awaitExisting( scope, HammingVectorEntity.class, 2L );
		EventualConsistentTestHelper.awaitExisting( scope, JaccardVectorEntity.class, 2L );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testRead(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertArrayEquals( new byte[]{ 1, 2, 3 }, em.find( HammingVectorEntity.class, 1L ).getEmbedding() );
			assertArrayEquals( new byte[]{ 1, 2, 3 }, em.find( JaccardVectorEntity.class, 1L ).getEmbedding() );

			assertArrayEquals( new byte[]{ 4, 5, 6 }, em.find( HammingVectorEntity.class, 2L ).getEmbedding() );
			assertArrayEquals( new byte[]{ 4, 5, 6 }, em.find( JaccardVectorEntity.class, 2L ).getEmbedding() );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = VectorDialectFeatureChecks.SupportsExpressionsInSelectClause.class)
	public void testCast(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final String literal = VectorTestHelper.vectorBinaryStringLiteral( new byte[] {1, 1, 1}, em );
			final Tuple vector = em.createSelectionQuery( "select cast(e.embedding as string), cast('" + literal + "' as binary_vector(3)) from HammingVectorEntity e where e.id = 1", Tuple.class )
					.getSingleResult();
			assertEquals( VectorTestHelper.vectorBinaryStringLiteral( V1, em ), vector.get( 0, String.class ) );
			assertArrayEquals( new byte[]{ 1, 1, 1 }, vector.get( 1, byte[].class ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsHammingDistance.class)
	public void testHammingDistance(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final byte[] vector = new byte[]{ 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery( "select e.id, hamming_distance(e.embedding, :vec) from HammingVectorEntity e order by 2", Tuple.class )
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( hammingDistanceBinary( V1, vector ), results.get( 0 ).get( 1, double.class ), 0D );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( hammingDistanceBinary( V2, vector ), results.get( 1 ).get( 1, double.class ), 0D );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsJaccardDistance.class)
	public void testJaccardDistance(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final byte[] vector = new byte[]{ 1, 1, 1 };
			final List<Tuple> results = em.createSelectionQuery( "select e.id, jaccard_distance(e.embedding, :vec) from JaccardVectorEntity e order by 2", Tuple.class )
					.setParameter( "vec", vector )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( jaccardDistanceBinary( V1, vector ), results.get( 0 ).get( 1, double.class ), 0.0000001D );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( jaccardDistanceBinary( V2, vector ), results.get( 1 ).get( 1, double.class ), 0.0000001D );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsVectorDims.class)
	public void testVectorDims(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<Tuple> results = em.createSelectionQuery( "select e.id, vector_dims(e.embedding) from HammingVectorEntity e order by e.id", Tuple.class )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( V1.length * 8, results.get( 0 ).get( 1 ) );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( V2.length * 8, results.get( 1 ).get( 1 ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsVectorNorm.class)
	@SkipForDialect(dialectClass = PostgreSQLDialect.class, matchSubTypes = true, reason = "Not supported with bit vectors")
	@SkipForDialect(dialectClass = OracleDialect.class, reason = "Oracle 23.9 bug")
	public void testVectorNorm(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			final List<Tuple> results = em.createSelectionQuery( "select e.id, vector_norm(e.embedding) from HammingVectorEntity e order by e.id", Tuple.class )
					.getResultList();
			assertEquals( 2, results.size() );
			assertEquals( 1L, results.get( 0 ).get( 0 ) );
			assertEquals( euclideanNormBinary( V1 ), results.get( 0 ).get( 1, double.class ), 0.0000002D );
			assertEquals( 2L, results.get( 1 ).get( 0 ) );
			assertEquals( euclideanNormBinary( V2 ), results.get( 1 ).get( 1, double.class ), 0.0000002D );
		} );
	}

	@MappedSuperclass
	public static abstract class AbstractVectorEntity {

		@Id
		private Long id;

		@Column( name = "embedding", nullable = false )
		@JdbcTypeCode(SqlTypes.VECTOR_BINARY)
		@Array(length = 24)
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

	@Entity( name = "HammingVectorEntity" )
	@Table( name = "hammingvectorentity" )
	public static class HammingVectorEntity extends AbstractVectorEntity {

		public HammingVectorEntity() {
		}

		public HammingVectorEntity(Long id, byte[] embedding) {
			super( id, embedding );
		}
	}

	@Entity( name = "JaccardVectorEntity" )
	@Table( name = "jaccardvectorentity" )
	public static class JaccardVectorEntity extends AbstractVectorEntity {

		public JaccardVectorEntity() {
		}

		public JaccardVectorEntity(Long id, byte[] embedding) {
			super( id, embedding );
		}
	}
}
