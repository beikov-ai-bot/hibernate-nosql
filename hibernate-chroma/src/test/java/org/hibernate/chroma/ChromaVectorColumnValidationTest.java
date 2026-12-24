/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.Length;
import org.hibernate.MappingException;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Chroma record has exactly one embedding and one document, so the mapping is validated during boot.
 */
@ServiceRegistry
@RequiresDialect(value = ChromaDialect.class)
public class ChromaVectorColumnValidationTest {

	@Test
	public void testMultipleVectorColumns(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> new MetadataSources( scope.getRegistry() )
						.addAnnotatedClass( MultipleVectorsEntity.class )
						.buildMetadata()
						.buildSessionFactory()
						.close()
		);
		assertTrue( exception.getMessage().contains( "multiple vector columns" ), exception.getMessage() );
	}

	@Test
	public void testMultipleLongTextColumns(ServiceRegistryScope scope) {
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> new MetadataSources( scope.getRegistry() )
						.addAnnotatedClass( MultipleLongTextsEntity.class )
						.buildMetadata()
						.buildSessionFactory()
						.close()
		);
		assertTrue( exception.getMessage().contains( "multiple long text columns" ), exception.getMessage() );
	}

	@Test
	public void testUnsupportedMetric(ServiceRegistryScope scope) {
		final MetadataImplementor metadata = (MetadataImplementor) new MetadataSources( scope.getRegistry() )
				.addAnnotatedClass( UnsupportedMetricEntity.class )
				.buildMetadata();
		final MappingException exception = assertThrows(
				MappingException.class,
				() -> metadata.getDatabase().getDialect().getTableExporter().getSqlCreateStrings(
						metadata.getEntityBinding( UnsupportedMetricEntity.class.getName() ).getTable(),
						metadata,
						null
				)
		);
		assertTrue( exception.getMessage().contains( "Unsupported metric [hamming]" ), exception.getMessage() );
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

	@Entity(name = "ReservedNameEntity")
	public static class ReservedNameEntity {
		@Id
		Long id;
		@Column(name = "#name")
		String name;
	}

	@Entity(name = "MultipleLongTextsEntity")
	public static class MultipleLongTextsEntity {
		@Id
		Long id;
		@Column(length = Length.LONG32)
		String content;
		@JdbcTypeCode(SqlTypes.LONG32VARCHAR)
		String summary;
	}

	@Entity(name = "MultipleVectorsEntity")
	public static class MultipleVectorsEntity {
		@Id
		Long id;
		@Column(name = "embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] other;
	}

	@Entity(name = "UnsupportedMetricEntity")
	@Table(indexes = @Index(name = "UnsupportedMetricEntity_embedding", columnList = "embedding", options = "metric=hamming"))
	public static class UnsupportedMetricEntity {
		@Id
		Long id;
		@Column(name = "embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
	}
}
