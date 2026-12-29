/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import org.hibernate.Length;
import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.PineconeCreateIndex;
import org.hibernate.pinecone.jdbc.PineconeDropIndex;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.config.spi.StandardConverters;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Index;
import org.hibernate.mapping.Table;
import org.hibernate.pinecone.PineconeDialect;
import org.hibernate.pinecone.PineconeSettings;
import org.hibernate.tool.schema.spi.Exporter;
import org.hibernate.type.SqlTypes;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pinecone is schemaless, so exporting a table only creates the index with the distance metric
 * that is configured through an index on the vector column.
 */
public class PineconeTableExporter implements Exporter<Table> {

	public static final PineconeTableExporter INSTANCE = new PineconeTableExporter();

	/**
	 * The distance metric to use when no index declares one.
	 */
	public static final String DEFAULT_SPACE = "cosine";

	private static final Pattern INDEX_NAME_PATTERN = Pattern.compile( "[a-z0-9]([a-z0-9-]{0,43}[a-z0-9])?" );
	// The number of dimensions of the vector of an index for a table without a vector column
	static final int MISSING_VECTOR_DIMENSION = 2;

	@Override
	public String[] getSqlCreateStrings(Table exportable, Metadata metadata, SqlStringGenerationContext context) {
		final String indexName = indexName( exportable, metadata );
		final PineconeCreateIndex definition = new PineconeCreateIndex( indexName );
		definition.setDimension( dimension( exportable, metadata ) );
		definition.setMetric( switch ( space( exportable, metadata ) ) {
			case "l2" -> "euclidean";
			case "ip" -> "dotproduct";
			default -> "cosine";
		} );
		// Only the Documents API names the vector field and has text fields
		final List<String> textFields = new ArrayList<>();
		final Dialect dialect = metadata.getDatabase().getDialect();
		for ( Column column : exportable.getColumns() ) {
			final int sqlTypeCode = column.getSqlTypeCode( metadata );
			if ( PineconeSqlAstTranslator.isSparseVector( sqlTypeCode ) ) {
				definition.setSparseField( column.getText( dialect ) );
			}
			else if ( PineconeSqlAstTranslator.isVector( sqlTypeCode ) ) {
				definition.setVectorField( column.getText( dialect ) );
			}
			else if ( isLongText( sqlTypeCode, column.getLength() ) ) {
				textFields.add( column.getText( dialect ) );
			}
		}
		if ( !textFields.isEmpty() ) {
			definition.setTextFields( textFields );
		}
		return new String[] { PineconeJsonHelper.serializeDefinition( definition ) };
	}

	/**
	 * Whether a column holds long text, which is the case for a column with a long text or character large object
	 * type, or for a text column with a length of at least {@link Length#LONG}.
	 */
	public static boolean isLongText(int jdbcTypeCode, Long length) {
		return switch ( jdbcTypeCode ) {
			case SqlTypes.LONGVARCHAR, SqlTypes.LONG32VARCHAR, SqlTypes.LONGNVARCHAR, SqlTypes.LONG32NVARCHAR,
				SqlTypes.CLOB, SqlTypes.NCLOB -> true;
			case SqlTypes.VARCHAR, SqlTypes.NVARCHAR -> length != null && length >= Length.LONG;
			default -> false;
		};
	}

	/**
	 * The number of dimensions of the dense vector of the index, or {@code null} for an index that only has a sparse vector.
	 */
	private static Integer dimension(Table table, Metadata metadata) {
		boolean sparseVector = false;
		for ( Column column : table.getColumns() ) {
			final int sqlTypeCode = column.getSqlTypeCode( metadata );
			if ( PineconeSqlAstTranslator.isSparseVector( sqlTypeCode ) ) {
				sparseVector = true;
			}
			else if ( PineconeSqlAstTranslator.isVector( sqlTypeCode ) ) {
				final Integer dimension = column.getArrayLength();
				if ( dimension == null ) {
					throw new MappingException( "The vector column [" + column.getName() + "] of table [" + table.getName()
							+ "] has no length, but Pinecone requires the number of dimensions of a vector. Specify it via @Array(length = ...)" );
				}
				return dimension;
			}
		}
		if ( sparseVector ) {
			return null;
		}
		if ( metadata.getDatabase().getDialect() instanceof PineconeDialect dialect && dialect.isAddMissingVectorField() ) {
			return MISSING_VECTOR_DIMENSION;
		}
		throw new MappingException( "Table [" + table.getName() + "] has no vector column, but Pinecone requires a vector "
				+ "for every record. Map a vector column or enable the setting " + PineconeSettings.ADD_MISSING_VECTOR_FIELD );
	}

	/**
	 * Determines the name of the index that the table is mapped to.
	 *
	 * @throws MappingException if the name is not a valid index name
	 * @see PineconeSettings#NORMALIZE_TABLE_NAMES
	 */
	public static String indexName(Table table, Metadata metadata) {
		final Identifier identifier = table.getNameIdentifier();
		final String tableName = identifier.getText();
		final boolean normalize = !identifier.isQuoted() && metadata.getDatabase().getServiceRegistry()
				.requireService( ConfigurationService.class )
				.getSetting( PineconeSettings.NORMALIZE_TABLE_NAMES, StandardConverters.BOOLEAN, false );
		final String indexName = normalize ? normalize( tableName ) : tableName;
		if ( !INDEX_NAME_PATTERN.matcher( indexName ).matches() ) {
			final StringBuilder message = new StringBuilder( "Invalid table name [" ).append( tableName )
					.append( "]. Pinecone requires an index name of 1-45 characters from [a-z0-9-], starting and ending with a character in [a-z0-9]" );
			if ( normalize ) {
				message.append( ", but the normalized name is [" ).append( indexName ).append( ']' );
			}
			else if ( !identifier.isQuoted() && INDEX_NAME_PATTERN.matcher( normalize( tableName ) ).matches() ) {
				message.append( ". Enable the setting " ).append( PineconeSettings.NORMALIZE_TABLE_NAMES )
						.append( " to use the name [" ).append( normalize( tableName ) ).append( ']' );
			}
			throw new MappingException( message.toString() );
		}
		return indexName;
	}

	private static String normalize(String tableName) {
		return tableName.toLowerCase( Locale.ROOT ).replace( '_', '-' );
	}

	/**
	 * Determines the distance metric of the index that the table is exported as: <code>cosine</code>, <code>l2</code> or <code>ip</code>.
	 */
	public static String space(Table table, Metadata metadata) {
		final Dialect dialect = metadata.getDatabase().getDialect();
		// The metric is configured through an index on the vector column
		String embeddingColumn = null;
		for ( Column column : table.getColumns() ) {
			final int sqlTypeCode = column.getSqlTypeCode( metadata );
			if ( PineconeSqlAstTranslator.isVector( sqlTypeCode ) && !PineconeSqlAstTranslator.isSparseVector( sqlTypeCode ) ) {
				embeddingColumn = column.getText( dialect );
			}
		}
		String space = null;
		for ( Index index : table.getIndexes().values() ) {
			if ( index.getColumnSpan() != 1
					|| !index.getSelectables().get( 0 ).getText( dialect ).equals( embeddingColumn ) ) {
				// Pinecone indexes all metadata automatically, so there is nothing to do for other indexes
				continue;
			}
			final String options = index.getOptions();
			if ( options != null ) {
				for ( String option : StringHelper.split( ",", options ) ) {
					final int assignmentIndex = option.indexOf( '=' );
					if ( assignmentIndex != -1
							&& "metric".equals( option.substring( 0, assignmentIndex ).trim().toLowerCase( Locale.ROOT ) ) ) {
						space = toSpace( option.substring( assignmentIndex + 1 ).trim(), index );
					}
				}
			}
		}
		return space == null ? DEFAULT_SPACE : space;
	}

	private static String toSpace(String metric, Index index) {
		return switch ( metric.toLowerCase( Locale.ROOT ) ) {
			case "cosine" -> "cosine";
			case "l2", "euclidean" -> "l2";
			case "ip", "inner_product" -> "ip";
			default -> throw new MappingException( "Unsupported metric [" + metric + "] for index [" + index.getName()
					+ "]. Pinecone supports the metrics cosine, l2 and ip" );
		};
	}

	@Override
	public String[] getSqlDropStrings(Table exportable, Metadata metadata, SqlStringGenerationContext context) {
		return new String[] {
				PineconeJsonHelper.serializeDefinition( new PineconeDropIndex( indexName( exportable, metadata ) ) )
		};
	}
}
