/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.dialect.Dialect;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Index;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.Table;
import org.hibernate.weaviate.jdbc.WeaviateCreateCollection;
import org.hibernate.weaviate.jdbc.WeaviateDropCollection;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;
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
 * Exports a table as Weaviate collection. The primary key column is the id of an object, every vector column
 * becomes a named vector of the collection, and every other column becomes a property.
 */
public class WeaviateTableExporter implements Exporter<Table> {

	public static final WeaviateTableExporter INSTANCE = new WeaviateTableExporter();

	/**
	 * The distance metric to use when no index declares one.
	 */
	public static final String DEFAULT_METRIC = "cosine";

	/**
	 * The names that Weaviate accepts for a collection, a property or a named vector, apart from the length.
	 */
	public static final Pattern NAME_PATTERN = Pattern.compile( "[_A-Za-z][_0-9A-Za-z]*" );
	private static final Pattern COLLECTION_NAME_PATTERN = Pattern.compile( "[A-Za-z][_0-9A-Za-z]{0,254}" );

	@Override
	public String[] getSqlCreateStrings(Table exportable, Metadata metadata, SqlStringGenerationContext context) {
		final Dialect dialect = metadata.getDatabase().getDialect();
		final String collectionName = collectionName( exportable );
		if ( !COLLECTION_NAME_PATTERN.matcher( collectionName ).matches() ) {
			throw new MappingException( "Invalid table name [" + collectionName
					+ "]. Weaviate requires a collection name of 1-255 letters, digits and underscores that starts with a letter" );
		}
		final Map<String, Column> columns = new HashMap<>();
		for ( Column column : exportable.getColumns() ) {
			columns.put( column.getText( dialect ), column );
		}
		final Map<String, String> metrics = vectorMetrics( exportable, metadata );
		// The columns that are part of an index, for which Weaviate creates the index that speeds up range filters
		final Set<String> indexedColumns = new TreeSet<>();
		for ( Index index : exportable.getIndexes().values() ) {
			for ( Selectable selectable : index.getSelectables() ) {
				final String columnName = selectable.getText( dialect );
				final Column column = columns.get( columnName );
				if ( column == null ) {
					throw new MappingException( "Index [" + index.getName() + "] on table [" + collectionName
							+ "] refers to [" + columnName + "], but Weaviate only supports indexes on columns" );
				}
				if ( WeaviateSqlAstTranslator.isVector( column.getSqlTypeCode( metadata ) ) ) {
					if ( index.getColumnSpan() != 1 ) {
						throw new MappingException( "Index [" + index.getName() + "] on table [" + collectionName
								+ "] contains the vector column [" + columnName + "] along with other columns, which Weaviate does not support" );
					}
				}
				else {
					indexedColumns.add( columnName );
				}
			}
		}
		// A table with a composite primary key has no column that can be the id of an object
		final Column idColumn = exportable.getPrimaryKey() != null && exportable.getPrimaryKey().getColumnSpan() == 1
				? exportable.getPrimaryKey().getColumn( 0 )
				: null;
		final WeaviateCreateCollection definition = new WeaviateCreateCollection( collectionName );
		for ( Column column : exportable.getColumns() ) {
			final String columnName = column.getText( dialect );
			if ( column == idColumn ) {
				continue;
			}
			final int sqlTypeCode = column.getSqlTypeCode( metadata );
			if ( WeaviateSqlAstTranslator.isVector( sqlTypeCode ) ) {
				if ( sqlTypeCode != SqlTypes.VECTOR && sqlTypeCode != SqlTypes.VECTOR_FLOAT32 ) {
					throw new MappingException( "The vector column [" + columnName + "] of table [" + collectionName
							+ "] is not a 32-bit float vector, which is the only vector type that Weaviate supports" );
				}
				definition.addVector( columnName, metrics.get( columnName ) );
			}
			else {
				final String dataType = dataType( column, collectionName, metadata );
				definition.addProperty(
						columnName,
						dataType,
						indexedColumns.contains( columnName ) && supportsRangeIndex( dataType )
				);
			}
		}
		return new String[] { WeaviateJsonHelper.serializeDefinition( definition ) };
	}

	private static boolean supportsRangeIndex(String dataType) {
		return dataType.equals( "int" ) || dataType.equals( "number" ) || dataType.equals( "date" );
	}

	/**
	 * Determines the distance metric by vector column of the table.
	 */
	public static Map<String, String> vectorMetrics(Table table, Metadata metadata) {
		final Dialect dialect = metadata.getDatabase().getDialect();
		final Map<String, String> metrics = new TreeMap<>();
		for ( Column column : table.getColumns() ) {
			if ( WeaviateSqlAstTranslator.isVector( column.getSqlTypeCode( metadata ) ) ) {
				metrics.put( column.getText( dialect ), DEFAULT_METRIC );
			}
		}
		// The metric of a vector is configured through an index on the vector column
		for ( Index index : table.getIndexes().values() ) {
			if ( index.getColumnSpan() == 1 ) {
				final String columnName = index.getSelectables().get( 0 ).getText( dialect );
				final String metric;
				if ( metrics.containsKey( columnName ) && ( metric = metric( index ) ) != null ) {
					metrics.put( columnName, metric );
				}
			}
		}
		return metrics;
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
			case "l2", "euclidean", "euclid", "l2-squared" -> "l2";
			case "ip", "inner_product", "dot" -> "ip";
			case "l1", "taxicab", "manhattan" -> "l1";
			case "hamming" -> "hamming";
			default -> throw new MappingException( "Unsupported metric [" + metric + "] for index [" + index.getName()
					+ "]. Weaviate supports the metrics cosine, l2, ip, l1 and hamming" );
		};
	}

	/**
	 * Determines the Weaviate data type of the property that the column is mapped to.
	 */
	private static String dataType(Column column, String collectionName, Metadata metadata) {
		final Type type = column.getValue().getType();
		if ( type instanceof BasicPluralType<?, ?> pluralType ) {
			final String elementDataType = dataType(
					pluralType.getElementType().getJdbcType().getDdlTypeCode(),
					pluralType.getElementType().getJavaType()
			);
			if ( elementDataType != null ) {
				// Weaviate has no array of binary data, so the elements are stored as Base64 encoded strings
				return ( elementDataType.equals( "blob" ) ? "text" : elementDataType ) + "[]";
			}
		}
		else {
			final String dataType = dataType( column.getSqlTypeCode( metadata ), type.getReturnedClass() );
			if ( dataType != null ) {
				return dataType;
			}
		}
		throw new MappingException( "Table [" + collectionName + "] has the column [" + column.getName()
				+ "], but Weaviate has no data type for the type [" + type.getName() + "]" );
	}

	private static String dataType(int typeCode, Class<?> javaType) {
		if ( UUID.class == javaType ) {
			return "uuid";
		}
		return switch ( typeCode ) {
			case SqlTypes.BOOLEAN, SqlTypes.BIT -> "boolean";
			case SqlTypes.TINYINT, SqlTypes.SMALLINT, SqlTypes.INTEGER, SqlTypes.BIGINT -> "int";
			case SqlTypes.REAL, SqlTypes.FLOAT, SqlTypes.DOUBLE, SqlTypes.NUMERIC, SqlTypes.DECIMAL -> "number";
			case SqlTypes.CHAR, SqlTypes.VARCHAR, SqlTypes.NCHAR, SqlTypes.NVARCHAR, SqlTypes.LONGVARCHAR,
					SqlTypes.LONGNVARCHAR, SqlTypes.LONG32VARCHAR, SqlTypes.LONG32NVARCHAR, SqlTypes.CLOB, SqlTypes.NCLOB,
					SqlTypes.ENUM, SqlTypes.NAMED_ENUM -> "text";
			case SqlTypes.UUID -> "uuid";
			case SqlTypes.DATE, SqlTypes.TIME, SqlTypes.TIME_WITH_TIMEZONE, SqlTypes.TIME_UTC, SqlTypes.TIMESTAMP,
					SqlTypes.TIMESTAMP_UTC, SqlTypes.TIMESTAMP_WITH_TIMEZONE -> "date";
			case SqlTypes.BINARY, SqlTypes.VARBINARY, SqlTypes.LONGVARBINARY, SqlTypes.LONG32VARBINARY,
					SqlTypes.BLOB -> "blob";
			default -> null;
		};
	}

	@Override
	public String[] getSqlDropStrings(Table exportable, Metadata metadata, SqlStringGenerationContext context) {
		return new String[] {
				WeaviateJsonHelper.serializeDefinition( new WeaviateDropCollection( collectionName( exportable ) ) )
		};
	}

	public static String collectionName(Table table) {
		return table.getQualifiedTableName().getTableName().toString();
	}
}
