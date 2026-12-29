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
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.nosql.testing.EventualConsistentTestHelper;
import org.hibernate.nosql.testing.IndexAdditionalMappingContributor;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

@DomainModel(annotatedClasses = {
		BinaryFloat16VectorTest.HammingVectorEntity.class,
		BinaryFloat16VectorTest.JaccardVectorEntity.class
})
@SessionFactory
@BootstrapServiceRegistry(
		javaServices = @BootstrapServiceRegistry.JavaService(
				role = AdditionalMappingContributor.class,
				impl = IndexAdditionalMappingContributor.class
		)
)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFloat16VectorType.class)
public class BinaryFloat16VectorTest extends BinaryFloatVectorTest {

	@BeforeEach
	@Override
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

	@Test
	@Override
	public void testRead(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertArrayEquals( new float[] { 1, 2, 3 }, em.find( HammingVectorEntity.class, 1L ).getEmbedding(), 0 );
			assertArrayEquals( new float[] { 1, 2, 3 }, em.find( JaccardVectorEntity.class, 1L ).getEmbedding(), 0 );

			assertArrayEquals( new float[] { 4, 5, 6 }, em.find( HammingVectorEntity.class, 2L ).getEmbedding(), 0 );
			assertArrayEquals( new float[] { 4, 5, 6 }, em.find( JaccardVectorEntity.class, 2L ).getEmbedding(), 0 );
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

	@Entity( name = "HammingVectorEntity" )
	@Table( name = "hammingvectorentity" )
	public static class HammingVectorEntity extends AbstractVectorEntity {

		public HammingVectorEntity() {
		}

		public HammingVectorEntity(Long id, float[] embedding) {
			super( id, embedding );
		}
	}

	@Entity( name = "JaccardVectorEntity" )
	@Table( name = "jaccardvectorentity" )
	public static class JaccardVectorEntity extends AbstractVectorEntity {

		public JaccardVectorEntity() {
		}

		public JaccardVectorEntity(Long id, float[] embedding) {
			super( id, embedding );
		}
	}
}
