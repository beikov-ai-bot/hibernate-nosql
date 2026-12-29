/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.MappingException;
import org.hibernate.annotations.Array;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.pinecone.internal.PineconeTableExporter;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A table is mapped to a Pinecone index, which restricts the table name and has exactly one dense vector,
 * so the mapping is validated during boot.
 */
@RequiresDialect(value = PineconeDialect.class)
public class PineconeMappingValidationTest {

	@Test
	public void testValidTableName() {
		assertEquals( "order-items", indexName( false, ValidNameEntity.class ) );
		assertEquals( "order-items", indexName( true, ValidNameEntity.class ) );
	}

	@Test
	public void testInvalidTableName() {
		// Table names are not normalized by default
		final String message = assertInvalid( false, UnquotedNameEntity.class );
		assertTrue( message.contains( "Invalid table name [Order_Items]" ), message );
		assertTrue( message.contains( PineconeSettings.NORMALIZE_TABLE_NAMES ), message );
		assertTrue( message.contains( "[order-items]" ), message );
	}

	@Test
	public void testNormalizedTableName() {
		assertEquals( "order-items", indexName( true, UnquotedNameEntity.class ) );
		// An entity without explicit table name uses the entity name
		assertEquals( "implicitnameentity", indexName( true, ImplicitNameEntity.class ) );
	}

	@Test
	public void testQuotedTableNameIsNotNormalized() {
		final String message = assertInvalid( true, QuotedNameEntity.class );
		assertTrue( message.contains( "Invalid table name [Order_Items]" ), message );
		// The setting does not help for a quoted name
		assertTrue( !message.contains( PineconeSettings.NORMALIZE_TABLE_NAMES ), message );
		assertEquals( "order-items", indexName( true, ValidQuotedNameEntity.class ) );
	}

	@Test
	public void testOtherInvalidCharactersAreRejected() {
		// Hibernate ORM quotes a name that is not a regular identifier, so it is not normalized
		String message = assertInvalid( true, DotNameEntity.class );
		assertTrue( message.contains( "Invalid table name [Article.Draft]" ), message );
		assertTrue( !message.contains( "normalized" ), message );
		// An index name must start with a letter or digit
		message = assertInvalid( true, LeadingUnderscoreNameEntity.class );
		assertTrue( message.contains( "the normalized name is [-audit]" ), message );
		message = assertInvalid( true, TooLongNameEntity.class );
		assertTrue( message.contains( "1-45 characters" ), message );
		// Without normalization, the setting is not suggested when it would not help
		message = assertInvalid( false, DotNameEntity.class );
		assertTrue( !message.contains( PineconeSettings.NORMALIZE_TABLE_NAMES ), message );
	}

	@Test
	public void testNormalizedTableNameCollision() {
		final String message = assertBootFailure( true, UnquotedNameEntity.class, ValidNameEntity.class );
		assertTrue( message.contains( "are both mapped to the Pinecone index [order-items]" ), message );
	}

	@Test
	public void testInvalidTableNameFailsBoot() {
		final String message = assertBootFailure( false, UnquotedNameEntity.class );
		assertTrue( message.contains( "Invalid table name [Order_Items]" ), message );
	}

	@Test
	public void testMultipleVectorColumns() {
		final String message = assertBootFailure( false, MultipleVectorsEntity.class );
		assertTrue( message.contains( "multiple vector columns" ), message );
	}

	@Test
	public void testReservedName() {
		final String message = assertBootFailure( false, ReservedNameEntity.class );
		assertTrue( message.contains( "does not support names that start with" ), message );
	}

	@Test
	public void testMissingVectorColumn() {
		final String message = assertCreateFailure( NoVectorEntity.class );
		assertTrue( message.contains( "has no vector column" ), message );
		assertTrue( message.contains( PineconeSettings.ADD_MISSING_VECTOR_FIELD ), message );
	}

	@Test
	public void testVectorColumnWithoutLength() {
		final String message = assertCreateFailure( NoLengthEntity.class );
		assertTrue( message.contains( "has no length" ), message );
	}

	@Test
	public void testUnsupportedMetric() {
		final String message = assertCreateFailure( UnsupportedMetricEntity.class );
		assertTrue( message.contains( "Unsupported metric [hamming]" ), message );
	}

	private static StandardServiceRegistry registry(boolean normalize) {
		return new StandardServiceRegistryBuilder()
				.applySetting( PineconeSettings.NORMALIZE_TABLE_NAMES, normalize )
				.build();
	}

	private static String indexName(boolean normalize, Class<?> entityClass) {
		try ( StandardServiceRegistry registry = registry( normalize ) ) {
			final MetadataImplementor metadata = (MetadataImplementor) new MetadataSources( registry )
					.addAnnotatedClass( entityClass )
					.buildMetadata();
			return PineconeTableExporter.indexName( metadata.getEntityBinding( entityClass.getName() ).getTable(), metadata );
		}
	}

	private static String assertInvalid(boolean normalize, Class<?> entityClass) {
		return assertThrows( MappingException.class, () -> indexName( normalize, entityClass ) ).getMessage();
	}

	private static String assertBootFailure(boolean normalize, Class<?>... entityClasses) {
		try ( StandardServiceRegistry registry = registry( normalize ) ) {
			return assertThrows(
					MappingException.class,
					() -> new MetadataSources( registry )
							.addAnnotatedClasses( entityClasses )
							.buildMetadata()
							.buildSessionFactory()
							.close()
			).getMessage();
		}
	}

	private static String assertCreateFailure(Class<?> entityClass) {
		try ( StandardServiceRegistry registry = registry( false ) ) {
			final MetadataImplementor metadata = (MetadataImplementor) new MetadataSources( registry )
					.addAnnotatedClass( entityClass )
					.buildMetadata();
			return assertThrows(
					MappingException.class,
					() -> metadata.getDatabase().getDialect().getTableExporter().getSqlCreateStrings(
							metadata.getEntityBinding( entityClass.getName() ).getTable(),
							metadata,
							null
					)
			).getMessage();
		}
	}

	@Entity(name = "ValidNameEntity")
	@Table(name = "order-items")
	public static class ValidNameEntity {
		@Id
		Long id;
	}

	@Entity(name = "UnquotedNameEntity")
	@Table(name = "Order_Items")
	public static class UnquotedNameEntity {
		@Id
		Long id;
	}

	@Entity(name = "QuotedNameEntity")
	@Table(name = "`Order_Items`")
	public static class QuotedNameEntity {
		@Id
		Long id;
	}

	@Entity(name = "ValidQuotedNameEntity")
	@Table(name = "`order-items`")
	public static class ValidQuotedNameEntity {
		@Id
		Long id;
	}

	@Entity(name = "ImplicitNameEntity")
	public static class ImplicitNameEntity {
		@Id
		Long id;
	}

	@Entity(name = "DotNameEntity")
	@Table(name = "Article.Draft")
	public static class DotNameEntity {
		@Id
		Long id;
	}

	@Entity(name = "LeadingUnderscoreNameEntity")
	@Table(name = "_audit")
	public static class LeadingUnderscoreNameEntity {
		@Id
		Long id;
	}

	@Entity(name = "TooLongNameEntity")
	@Table(name = "a_table_name_that_is_longer_than_the_45_characters_of_an_index_name")
	public static class TooLongNameEntity {
		@Id
		Long id;
	}

	@Entity(name = "ReservedNameEntity")
	@Table(name = "reservednameentity")
	public static class ReservedNameEntity {
		@Id
		Long id;
		@Column(name = "#name")
		String name;
	}

	@Entity(name = "NoVectorEntity")
	@Table(name = "novectorentity")
	public static class NoVectorEntity {
		@Id
		Long id;
	}

	@Entity(name = "NoLengthEntity")
	@Table(name = "nolengthentity")
	public static class NoLengthEntity {
		@Id
		Long id;
		@JdbcTypeCode(SqlTypes.VECTOR)
		float[] embedding;
	}

	@Entity(name = "MultipleVectorsEntity")
	@Table(name = "multiplevectorsentity")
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
	@Table(name = "unsupportedmetricentity",
			indexes = @Index(name = "UnsupportedMetricEntity_embedding", columnList = "embedding", options = "metric=hamming"))
	public static class UnsupportedMetricEntity {
		@Id
		Long id;
		@Column(name = "embedding")
		@JdbcTypeCode(SqlTypes.VECTOR)
		@Array(length = 3)
		float[] embedding;
	}
}
