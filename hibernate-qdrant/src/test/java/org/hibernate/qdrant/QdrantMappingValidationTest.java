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
import org.hibernate.MappingException;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.qdrant.jdbc.QdrantCreateCollection;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.type.SqlTypes;
import org.hibernate.vector.SparseFloatVector;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mapping is validated when the session factory is built and when the schema is exported.
 */
@ServiceRegistry
@RequiresDialect(value = QdrantDialect.class)
public class QdrantMappingValidationTest {

	@Test
	public void testStringId(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> new MetadataSources( scope.getRegistry() )
						.addAnnotatedClass( StringIdEntity.class )
						.buildMetadata()
						.buildSessionFactory()
						.close()
		);
		assertTrue( exception.getMessage().contains( "only supports non-negative integer ids and UUID ids" ),
				exception.getMessage() );
	}

	@Test
	public void testJakartaNoSqlStringId(ServiceRegistryScope scope) {
		// A Jakarta NoSQL entity is only bound after the additional mapping contributors ran
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> new MetadataSources( scope.getRegistry() )
						.addAnnotatedClass( JakartaNoSqlStringIdEntity.class )
						.buildMetadata()
						.buildSessionFactory()
						.close()
		);
		assertTrue( exception.getMessage().contains( "only supports non-negative integer ids and UUID ids" ),
				exception.getMessage() );
	}

	@Test
	public void testReservedName(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> new MetadataSources( scope.getRegistry() )
						.addAnnotatedClass( ReservedNameEntity.class )
						.buildMetadata()
						.buildSessionFactory()
						.close()
		);
		assertTrue( exception.getMessage().contains( "does not support names that start with" ), exception.getMessage() );
	}

	@Test
	public void testUnsupportedMetric(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> createStrings( scope, UnsupportedMetricEntity.class )
		);
		assertTrue( exception.getMessage().contains( "Unsupported metric [hamming]" ), exception.getMessage() );
	}

	@Test
	public void testUnsupportedSparseMetric(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> createStrings( scope, SparseCosineEntity.class )
		);
		assertTrue(
				exception.getMessage().contains( "only supports the metric ip for the sparse vector column [embedding]" ),
				exception.getMessage()
		);
	}

	@Test
	public void testSparseVectorWithoutLength(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> createStrings( scope, SparseWithoutLengthEntity.class )
		);
		assertTrue(
				exception.getMessage().contains( "The sparse vector column [embedding] has no length" ),
				exception.getMessage()
		);
	}

	@Test
	public void testVectorWithoutLength(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> createStrings( scope, VectorWithoutLengthEntity.class )
		);
		assertTrue( exception.getMessage().contains( "has no length" ), exception.getMessage() );
	}

	@Test
	public void testCollectionDefinition(ServiceRegistryScope scope) {
		final String[] createStrings = createStrings( scope, MultipleVectorsEntity.class );
		assertEquals( 1, createStrings.length );
		final QdrantCreateCollection definition =
				(QdrantCreateCollection) QdrantJsonHelper.parseDefinition( createStrings[0] );
		assertEquals( "MultipleVectorsEntity", definition.getCollection() );
		// Every vector column becomes a named vector
		assertEquals(
				Map.of(
						"embedding", new QdrantCreateCollection.Vector( 3, "cosine" ),
						"other_embedding", new QdrantCreateCollection.Vector( 4, "l1" ),
						"half_embedding", new QdrantCreateCollection.Vector( 2, "cosine", "float16" ),
						"byte_embedding", new QdrantCreateCollection.Vector( 5, "cosine", "uint8" )
				),
				definition.getVectors()
		);
		// A sparse vector is defined separately, since it has neither a size nor a metric
		assertEquals( List.of( "sparse_embedding" ), definition.getSparseVectors() );
		// Every column of an index gets a payload index of the type of the column
		assertEquals(
				Map.of(
						"name", "keyword",
						"rating", "integer",
						"score", "float",
						"active", "bool",
						"created", "datetime",
						"tags", "keyword",
						"ref", "uuid"
				),
				definition.getPayloadIndexes()
		);
	}

	private static String[] createStrings(ServiceRegistryScope scope, Class<?> entityClass) {
		final MetadataImplementor metadata = (MetadataImplementor) new MetadataSources( scope.getRegistry() )
				.addAnnotatedClass( entityClass )
				.buildMetadata();
		return metadata.getDatabase().getDialect().getTableExporter().getSqlCreateStrings(
				metadata.getEntityBinding( entityClass.getName() ).getTable(),
				metadata,
				null
		);
	}

	@Entity(name = "ReservedNameEntity")
	public static class ReservedNameEntity {
		@Id
		Long id;
		@Column(name = "#name")
		String name;
	}

	@Entity(name = "StringIdEntity")
	public static class StringIdEntity {
		@Id
		String id;
		String name;
	}

	@Entity(name = "VectorWithoutLengthEntity")
	public static class VectorWithoutLengthEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.VECTOR)
		float[] embedding;
	}

	@Entity(name = "MultipleVectorsEntity")
	@Table(name = "MultipleVectorsEntity", indexes = {
			@Index(name = "idx_other", columnList = "other_embedding", options = "metric=l1"),
			@Index(name = "idx_name_rating", columnList = "name, rating"),
			@Index(name = "idx_score", columnList = "score"),
			@Index(name = "idx_active", columnList = "active"),
			@Index(name = "idx_created", columnList = "created"),
			@Index(name = "idx_tags", columnList = "tags"),
			@Index(name = "idx_ref", columnList = "ref")
	})
	public static class MultipleVectorsEntity {
		@Id
		Long id;
		String name;
		Integer rating;
		Double score;
		boolean active;
		Instant created;
		String[] tags;
		UUID ref;
		@Column(name = "embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
		@Column(name = "other_embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 4)
		float[] otherEmbedding;
		@Column(name = "half_embedding")
		@JdbcTypeCode(SqlTypes.VECTOR_FLOAT16)
		@Array(length = 2)
		float[] halfEmbedding;
		@Column(name = "byte_embedding")
		@JdbcTypeCode(QdrantTypes.VECTOR_UINT8)
		@Array(length = 5)
		byte[] byteEmbedding;
		@Column(name = "sparse_embedding")
		@JdbcTypeCode(SqlTypes.SPARSE_VECTOR_FLOAT32)
		@Array(length = 100)
		SparseFloatVector sparseEmbedding;
	}

	@Entity(name = "UnsupportedMetricEntity")
	@Table(name = "UnsupportedMetricEntity", indexes = @Index(name = "idx", columnList = "embedding", options = "metric=hamming"))
	public static class UnsupportedMetricEntity {
		@Id
		Long id;
		@Column(name = "embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
	}

	@Entity(name = "SparseCosineEntity")
	@Table(indexes = @Index(name = "idx_sparse", columnList = "embedding", options = "metric=cosine"))
	public static class SparseCosineEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.SPARSE_VECTOR_FLOAT32)
		@Array(length = 100)
		SparseFloatVector embedding;
	}

	@Entity(name = "SparseWithoutLengthEntity")
	public static class SparseWithoutLengthEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.SPARSE_VECTOR_FLOAT32)
		SparseFloatVector embedding;
	}

	@jakarta.nosql.Entity("JakartaNoSqlStringIdEntity")
	public static class JakartaNoSqlStringIdEntity {
		@jakarta.nosql.Id("id")
		String id;
		@jakarta.nosql.Column
		String name;
	}
}
