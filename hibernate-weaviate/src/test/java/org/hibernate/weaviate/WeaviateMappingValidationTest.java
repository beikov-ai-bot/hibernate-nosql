/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate;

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
import org.hibernate.weaviate.jdbc.WeaviateCreateCollection;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mapping is validated when the session factory is built and when the schema is exported.
 */
@ServiceRegistry
@RequiresDialect(value = WeaviateDialect.class)
public class WeaviateMappingValidationTest {

	private static MappingException buildFailure(ServiceRegistryScope scope, Class<?> entityClass) {
		return assertThrows(
				MappingException.class,
				() -> new MetadataSources( scope.getRegistry() )
						.addAnnotatedClass( entityClass )
						.buildMetadata()
						.buildSessionFactory()
						.close()
		);
	}

	@Test
	public void testStringId(ServiceRegistryScope scope) {
		final MappingException exception = buildFailure( scope, StringIdEntity.class );
		assertTrue( exception.getMessage().contains( "only supports integer ids and UUID ids" ), exception.getMessage() );
	}

	@Test
	public void testJakartaNoSqlStringId(ServiceRegistryScope scope) {
		// A Jakarta NoSQL entity is only bound after the additional mapping contributors ran
		final MappingException exception = buildFailure( scope, JakartaNoSqlStringIdEntity.class );
		assertTrue( exception.getMessage().contains( "only supports integer ids and UUID ids" ), exception.getMessage() );
	}

	@Test
	public void testReservedName(ServiceRegistryScope scope) {
		final MappingException exception = buildFailure( scope, ReservedNameEntity.class );
		assertTrue( exception.getMessage().contains( "reserves the names" ), exception.getMessage() );
	}

	@Test
	public void testInvalidName(ServiceRegistryScope scope) {
		final MappingException exception = buildFailure( scope, InvalidNameEntity.class );
		assertTrue( exception.getMessage().contains( "only supports names" ), exception.getMessage() );
	}

	@Test
	public void testUnsupportedMetric(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> createStrings( scope, UnsupportedMetricEntity.class )
		);
		assertTrue( exception.getMessage().contains( "Unsupported metric [jaccard]" ), exception.getMessage() );
	}

	@Test
	public void testUnsupportedVectorType(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> createStrings( scope, ByteVectorEntity.class )
		);
		assertTrue( exception.getMessage().contains( "is not a 32-bit float vector" ), exception.getMessage() );
	}

	@Test
	public void testCollectionDefinition(ServiceRegistryScope scope) {
		final String[] createStrings = createStrings( scope, MultipleVectorsEntity.class );
		assertEquals( 1, createStrings.length );
		final WeaviateCreateCollection definition =
				(WeaviateCreateCollection) WeaviateJsonHelper.parseDefinition( createStrings[0] );
		assertEquals( "MultipleVectorsEntity", definition.getCollection() );
		// Every vector column becomes a named vector
		assertEquals(
				Map.of(
						"embedding", new WeaviateCreateCollection.Vector( "cosine" ),
						"other_embedding", new WeaviateCreateCollection.Vector( "l1" ),
						"bits", new WeaviateCreateCollection.Vector( "hamming" )
				),
				definition.getVectors()
		);
		// Every other column but the id becomes a property, and an index on a number or date column
		// makes Weaviate create the index for range conditions
		assertEquals(
				Map.of(
						"name", new WeaviateCreateCollection.Property( "text", false ),
						"rating", new WeaviateCreateCollection.Property( "int", true ),
						"score", new WeaviateCreateCollection.Property( "number", true ),
						"price", new WeaviateCreateCollection.Property( "number", false ),
						"active", new WeaviateCreateCollection.Property( "boolean", false ),
						"created", new WeaviateCreateCollection.Property( "date", true ),
						"tags", new WeaviateCreateCollection.Property( "text[]", false ),
						"ref", new WeaviateCreateCollection.Property( "uuid", false ),
						"data", new WeaviateCreateCollection.Property( "blob", false )
				),
				definition.getProperties()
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
		@Column(name = "pk")
		Long pk;
		@Column(name = "id")
		String name;
	}

	@Entity(name = "InvalidNameEntity")
	public static class InvalidNameEntity {
		@Id
		Long id;
		@Column(name = "first-name")
		String name;
	}

	@Entity(name = "StringIdEntity")
	public static class StringIdEntity {
		@Id
		String id;
		String name;
	}

	@Entity(name = "MultipleVectorsEntity")
	@Table(name = "MultipleVectorsEntity", indexes = {
			@Index(name = "idx_other", columnList = "other_embedding", options = "metric=l1"),
			@Index(name = "idx_bits", columnList = "bits", options = "metric=hamming"),
			@Index(name = "idx_name_rating", columnList = "name, rating"),
			@Index(name = "idx_score", columnList = "score"),
			@Index(name = "idx_created", columnList = "created")
	})
	public static class MultipleVectorsEntity {
		@Id
		Long id;
		String name;
		Integer rating;
		Double score;
		java.math.BigDecimal price;
		boolean active;
		Instant created;
		String[] tags;
		UUID ref;
		byte[] data;
		@Column(name = "embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
		@Column(name = "other_embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 4)
		float[] otherEmbedding;
		@Column(name = "bits")
		@JdbcTypeCode(SqlTypes.VECTOR_FLOAT32)
		@Array(length = 2)
		float[] bits;
	}

	@Entity(name = "UnsupportedMetricEntity")
	@Table(name = "UnsupportedMetricEntity", indexes = @Index(name = "idx", columnList = "embedding", options = "metric=jaccard"))
	public static class UnsupportedMetricEntity {
		@Id
		Long id;
		@Column(name = "embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
	}

	@Entity(name = "ByteVectorEntity")
	public static class ByteVectorEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.VECTOR_INT8)
		@Array(length = 3)
		byte[] embedding;
	}

	@jakarta.nosql.Entity("JakartaNoSqlStringIdEntity")
	public static class JakartaNoSqlStringIdEntity {
		@jakarta.nosql.Id("id")
		String id;
		@jakarta.nosql.Column
		String name;
	}
}
