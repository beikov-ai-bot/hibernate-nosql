/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.internal;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.chroma.jdbc.ChromaJsonHelper;
import org.hibernate.chroma.jdbc.ChromaCreateCollection;
import org.hibernate.chroma.jdbc.ChromaDropCollection;
import org.hibernate.dialect.Dialect;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Index;
import org.hibernate.mapping.Table;
import org.hibernate.tool.schema.spi.Exporter;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Chroma is schemaless, so exporting a table only creates the collection with the distance metric
 * that is configured through an index on the vector column.
 */
public class ChromaTableExporter implements Exporter<Table> {

	public static final ChromaTableExporter INSTANCE = new ChromaTableExporter();

	/**
	 * The distance metric to use when no index declares one.
	 */
	public static final String DEFAULT_SPACE = "cosine";

	private static final Pattern COLLECTION_NAME_PATTERN =
			Pattern.compile( "[a-zA-Z0-9][a-zA-Z0-9._-]{1,510}[a-zA-Z0-9]" );

	@Override
	public String[] getSqlCreateStrings(Table exportable, Metadata metadata, SqlStringGenerationContext context) {
		final String collectionName = collectionName( exportable );
		if ( !COLLECTION_NAME_PATTERN.matcher( collectionName ).matches() ) {
			throw new MappingException( "Invalid table name [" + collectionName
					+ "]. Chroma requires a collection name containing 3-512 characters from [a-zA-Z0-9._-], starting and ending with a character in [a-zA-Z0-9]" );
		}
		final ChromaCreateCollection definition = new ChromaCreateCollection( collectionName );
		definition.setSpace( space( exportable, metadata ) );
		return new String[] { ChromaJsonHelper.serializeDefinition( definition ) };
	}

	/**
	 * Determines the distance metric of the collection that the table is exported as.
	 */
	public static String space(Table table, Metadata metadata) {
		final Dialect dialect = metadata.getDatabase().getDialect();
		// The metric is configured through an index on the vector column
		String embeddingColumn = null;
		for ( Column column : table.getColumns() ) {
			if ( ChromaSqlAstTranslator.isVector( column.getSqlTypeCode( metadata ) ) ) {
				embeddingColumn = column.getText( dialect );
			}
		}
		String space = null;
		for ( Index index : table.getIndexes().values() ) {
			if ( index.getColumnSpan() != 1
					|| !index.getSelectables().get( 0 ).getText( dialect ).equals( embeddingColumn ) ) {
				// Chroma indexes all metadata automatically, so there is nothing to do for other indexes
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
					+ "]. Chroma supports the metrics cosine, l2 and ip" );
		};
	}

	@Override
	public String[] getSqlDropStrings(Table exportable, Metadata metadata, SqlStringGenerationContext context) {
		return new String[] {
				ChromaJsonHelper.serializeDefinition( new ChromaDropCollection( collectionName( exportable ) ) )
		};
	}

	public static String collectionName(Table table) {
		return table.getQualifiedTableName().getTableName().toString();
	}
}
