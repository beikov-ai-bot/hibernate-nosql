/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.internal;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.chroma.ChromaDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;

import java.util.HashSet;
import java.util.Set;

/**
 * Validates that the mapping fits the Chroma data model, and tells the {@link ChromaCollectionMetrics} service
 * of a session factory which distance metric the collections use, since that is only known to the boot model.
 * <p>
 * A Chroma record has exactly one embedding, so a table can have at most one vector column, which is mapped
 * to the embedding. Likewise, a record has one document, so a table can have at most one long text column,
 * which is mapped to the document.
 * <p>
 * The mapping is validated here rather than in an {@link org.hibernate.boot.spi.AdditionalMappingContributor},
 * since the entities that such a contributor adds, like the Jakarta NoSQL entities, are only bound
 * after all contributors ran.
 */
public class ChromaIntegrator implements Integrator {

	@Override
	public void integrate(Metadata metadata, BootstrapContext bootstrapContext, SessionFactoryImplementor sessionFactory) {
		if ( !( sessionFactory.getJdbcServices().getDialect() instanceof ChromaDialect dialect ) ) {
			return;
		}
		validate( metadata, dialect );
		final ChromaCollectionMetrics collectionMetrics =
				sessionFactory.getServiceRegistry().requireService( ChromaCollectionMetrics.class );
		for ( Namespace namespace : metadata.getDatabase().getNamespaces() ) {
			for ( Table table : namespace.getTables() ) {
				if ( table.isPhysicalTable() ) {
					collectionMetrics.register(
							ChromaTableExporter.collectionName( table ),
							ChromaTableExporter.space( table, metadata )
					);
				}
			}
		}
	}

	private static void validate(Metadata metadata, ChromaDialect dialect) {
		final Set<Table> tables = new HashSet<>();
		for ( PersistentClass entityBinding : metadata.getEntityBindings() ) {
			final Table table = entityBinding.getTable();
			if ( !tables.add( table ) ) {
				continue;
			}
			for ( Column column : table.getColumns() ) {
				final String columnName = column.getName();
				if ( columnName.startsWith( "#" ) || columnName.startsWith( "$" ) ) {
					throw new MappingException( "Table [" + table.getName() + "] has the column [" + columnName
							+ "], but Chroma does not support names that start with '#' or '$'" );
				}
			}
			String vectorColumnName = null;
			for ( Column column : table.getColumns() ) {
				if ( !ChromaSqlAstTranslator.isVector( column.getSqlTypeCode( metadata ) ) ) {
					continue;
				}
				final String columnName = column.getText( dialect );
				if ( vectorColumnName != null ) {
					throw new MappingException( "Table [" + table.getName() + "] has multiple vector columns ["
							+ vectorColumnName + ", " + columnName + "], but Chroma only supports a single vector column per table" );
				}
				vectorColumnName = columnName;
			}
			String documentColumnName = null;
			for ( Column column : table.getColumns() ) {
				if ( !ChromaSqlAstTranslator.isLongText( column.getSqlTypeCode( metadata ), column.getLength() ) ) {
					continue;
				}
				final String columnName = column.getText( dialect );
				if ( documentColumnName != null ) {
					throw new MappingException( "Table [" + table.getName() + "] has multiple long text columns ["
							+ documentColumnName + ", " + columnName + "], but Chroma only supports a single long text column per table, which is mapped to the document" );
				}
				documentColumnName = columnName;
			}
		}
	}
}
