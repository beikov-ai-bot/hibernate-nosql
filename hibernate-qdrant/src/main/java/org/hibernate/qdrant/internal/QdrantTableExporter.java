/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.internal;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.dialect.Dialect;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Index;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.Table;
import org.hibernate.qdrant.QdrantTypes;
import org.hibernate.qdrant.jdbc.QdrantCreateCollection;
import org.hibernate.qdrant.jdbc.QdrantDropCollection;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.tool.schema.spi.Exporter;
import org.hibernate.type.BasicPluralType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.Type;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Exports a table as Qdrant collection. Every vector column becomes a named vector of the collection,
 * and every index on other columns becomes a payload index.
 */
public class QdrantTableExporter implements Exporter<Table> {

	public static final QdrantTableExporter INSTANCE = new QdrantTableExporter();

	/**
	 * The distance metric to use when no index declares one.
	 */
	public static final String DEFAULT_METRIC = "cosine";

	/**
	 * The distance metric of a sparse vector, which can't be configured.
	 */
	public static final String SPARSE_METRIC = "ip";

	private static final Pattern COLLECTION_NAME_PATTERN = Pattern.compile( "[^<>:\"/\\\\|?*\\s\\x00-\\x1F]{1,255}" );

	@Override
	public String[] getSqlCreateStrings(Table exportable, Metadata metadata, SqlStringGenerationContext context) {
		final Dialect dialect = metadata.getDatabase().getDialect();
		final String collectionName = collectionName( exportable );
		if ( !COLLECTION_NAME_PATTERN.matcher( collectionName ).matches() ) {
			throw new MappingException( "Invalid table name [" + collectionName
					+ "]. Qdrant requires a collection name of 1-255 characters without whitespace and without any of <>:\"/\\|?*" );
		}
		final Map<String, Column> columns = new HashMap<>();
		for ( Column column : exportable.getColumns() ) {
			columns.put( column.getText( dialect ), column );
		}
		final Map<String, String> metrics = vectorMetrics( exportable, metadata );
		final QdrantCreateCollection definition = new QdrantCreateCollection( collectionName );
		for ( Index index : exportable.getIndexes().values() ) {
			for ( Selectable selectable : index.getSelectables() ) {
				final String columnName = selectable.getText( dialect );
				final Column column = columns.get( columnName );
				if ( column == null ) {
					throw new MappingException( "Index [" + index.getName() + "] on table [" + collectionName
							+ "] refers to [" + columnName + "], but Qdrant only supports indexes on columns" );
				}
				if ( QdrantSqlAstTranslator.isVector( column.getSqlTypeCode( metadata ) ) ) {
					if ( index.getColumnSpan() != 1 ) {
						throw new MappingException( "Index [" + index.getName() + "] on table [" + collectionName
								+ "] contains the vector column [" + columnName + "] along with other columns, which Qdrant does not support" );
					}
				}
				else if ( !exportable.getPrimaryKey().containsColumn( column ) ) {
					// Qdrant has no composite indexes, so every column of an index gets its own payload index
					definition.addPayloadIndex( columnName, payloadIndexType( column, index, metadata ) );
				}
			}
		}
		for ( Column column : exportable.getColumns() ) {
			if ( QdrantSqlAstTranslator.isVector( column.getSqlTypeCode( metadata ) ) ) {
				final String columnName = column.getText( dialect );
				if ( isSparse( column, metadata ) ) {
					// A sparse vector has neither a fixed number of dimensions nor a configurable metric
					definition.addSparseVector( columnName );
					continue;
				}
				final Integer dimensions = column.getArrayLength();
				if ( dimensions == null ) {
					throw new MappingException( "The vector column [" + columnName + "] of table [" + collectionName
							+ "] has no length, but Qdrant requires the number of dimensions of a vector. Specify it via @Array(length = ...)" );
				}
				definition.addVector( columnName, dimensions, metrics.get( columnName ), datatype( column, metadata ) );
			}
		}
		return new String[] { QdrantJsonHelper.serializeDefinition( definition ) };
	}

	/**
	 * Determines the distance metric by vector column of the table.
	 */
	public static Map<String, String> vectorMetrics(Table table, Metadata metadata) {
		final Dialect dialect = metadata.getDatabase().getDialect();
		final Map<String, String> metrics = new TreeMap<>();
		final Set<String> sparseColumns = new TreeSet<>();
		for ( Column column : table.getColumns() ) {
			if ( QdrantSqlAstTranslator.isVector( column.getSqlTypeCode( metadata ) ) ) {
				final String columnName = column.getText( dialect );
				if ( isSparse( column, metadata ) ) {
					metrics.put( columnName, SPARSE_METRIC );
					sparseColumns.add( columnName );
				}
				else {
					metrics.put( columnName, DEFAULT_METRIC );
				}
			}
		}
		// The metric of a vector is configured through an index on the vector column
		for ( Index index : table.getIndexes().values() ) {
			if ( index.getColumnSpan() == 1 ) {
				final String columnName = index.getSelectables().get( 0 ).getText( dialect );
				final String metric;
				if ( metrics.containsKey( columnName ) && ( metric = metric( index ) ) != null ) {
					if ( sparseColumns.contains( columnName ) && !SPARSE_METRIC.equals( metric ) ) {
						throw new MappingException( "Unsupported metric [" + metric + "] for index [" + index.getName()
								+ "]. Qdrant only supports the metric ip for the sparse vector column [" + columnName + "]" );
					}
					metrics.put( columnName, metric );
				}
			}
		}
		return metrics;
	}

	/**
	 * Determines the vector columns of the table that Qdrant normalizes when storing them,
	 * which are the float vectors that use the <code>cosine</code> metric.
	 */
	public static Set<String> normalizedVectorColumns(Table table, Metadata metadata, Map<String, String> vectorMetrics) {
		final Dialect dialect = metadata.getDatabase().getDialect();
		final Set<String> normalizedVectorColumns = new TreeSet<>();
		for ( Column column : table.getColumns() ) {
			final String columnName = column.getText( dialect );
			if ( "cosine".equals( vectorMetrics.get( columnName ) ) && !"uint8".equals( datatype( column, metadata ) ) ) {
				normalizedVectorColumns.add( columnName );
			}
		}
		return normalizedVectorColumns;
	}

	private static boolean isSparse(Column column, Metadata metadata) {
		return column.getSqlTypeCode( metadata ) == SqlTypes.SPARSE_VECTOR_FLOAT32;
	}

	/**
	 * Determines the datatype that Qdrant stores the dimensions of the vector column as,
	 * or <code>null</code> for the default, which is a 32-bit float.
	 */
	private static String datatype(Column column, Metadata metadata) {
		return switch ( column.getSqlTypeCode( metadata ) ) {
			case SqlTypes.VECTOR_FLOAT16 -> "float16";
			case QdrantTypes.VECTOR_UINT8 -> "uint8";
			default -> null;
		};
	}

	private static String metric(Index index) {
		String metric = null;
		final String options = index.getOptions();
		if ( options != null ) {
			for ( String option : StringHelper.split( ",", options ) ) {
				final int assignmentIndex = option.indexOf( '=' );
				if ( assignmentIndex != -1
						&& "metric".equals( option.substring( 0, assignmentIndex ).trim().toLowerCase( Locale.ROOT ) ) ) {
					metric = toMetric( option.substring( assignmentIndex + 1 ).trim(), index );
				}
			}
		}
		return metric;
	}

	private static String toMetric(String metric, Index index) {
		return switch ( metric.toLowerCase( Locale.ROOT ) ) {
			case "cosine" -> "cosine";
			case "l2", "euclidean", "euclid" -> "l2";
			case "ip", "inner_product", "dot" -> "ip";
			case "l1", "taxicab", "manhattan" -> "l1";
			default -> throw new MappingException( "Unsupported metric [" + metric + "] for index [" + index.getName()
					+ "]. Qdrant supports the metrics cosine, l2, ip and l1" );
		};
	}

	/**
	 * Determines the type of the payload index from the type of the values that the column stores.
	 */
	private static String payloadIndexType(Column column, Index index, Metadata metadata) {
		final Type type = column.getValue().getType();
		final int typeCode;
		final Class<?> javaType;
		if ( type instanceof BasicPluralType<?, ?> pluralType ) {
			// The elements of an array are indexed
			typeCode = pluralType.getElementType().getJdbcType().getDdlTypeCode();
			javaType = pluralType.getElementType().getJavaType();
		}
		else {
			typeCode = column.getSqlTypeCode( metadata );
			javaType = type.getReturnedClass();
		}
		if ( UUID.class == javaType ) {
			return "uuid";
		}
		return switch ( typeCode ) {
			case SqlTypes.BOOLEAN, SqlTypes.BIT -> "bool";
			case SqlTypes.TINYINT, SqlTypes.SMALLINT, SqlTypes.INTEGER, SqlTypes.BIGINT -> "integer";
			case SqlTypes.REAL, SqlTypes.FLOAT, SqlTypes.DOUBLE, SqlTypes.NUMERIC, SqlTypes.DECIMAL -> "float";
			case SqlTypes.CHAR, SqlTypes.VARCHAR, SqlTypes.NCHAR, SqlTypes.NVARCHAR, SqlTypes.LONGVARCHAR,
					SqlTypes.LONGNVARCHAR, SqlTypes.LONG32VARCHAR, SqlTypes.LONG32NVARCHAR, SqlTypes.CLOB, SqlTypes.NCLOB,
					SqlTypes.ENUM, SqlTypes.NAMED_ENUM, SqlTypes.TIME, SqlTypes.TIME_WITH_TIMEZONE, SqlTypes.TIME_UTC,
					SqlTypes.UUID -> "keyword";
			case SqlTypes.DATE, SqlTypes.TIMESTAMP, SqlTypes.TIMESTAMP_UTC, SqlTypes.TIMESTAMP_WITH_TIMEZONE -> "datetime";
			default -> throw new MappingException( "Index [" + index.getName() + "] contains the column ["
					+ column.getName() + "], but Qdrant does not support a payload index for its type" );
		};
	}

	@Override
	public String[] getSqlDropStrings(Table exportable, Metadata metadata, SqlStringGenerationContext context) {
		return new String[] {
				QdrantJsonHelper.serializeDefinition( new QdrantDropCollection( collectionName( exportable ) ) )
		};
	}

	public static String collectionName(Table table) {
		return table.getQualifiedTableName().getTableName().toString();
	}
}
