/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.pinecone.PineconeDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Validates that the mapping fits the Pinecone data model, and tells the {@link PineconeIndexMetrics} service
 * of a session factory which index a table is stored in and which distance metric it uses, since that is only known to the boot model.
 * <p>
 * A Pinecone index has one slot for a dense vector and one for a sparse vector, so a table can have
 * at most one vector column of each kind.
 * <p>
 * The mapping is validated here rather than in an {@link org.hibernate.boot.spi.AdditionalMappingContributor},
 * since the entities that such a contributor adds, like the Jakarta NoSQL entities, are only bound
 * after all contributors ran.
 */
public class PineconeIntegrator implements Integrator {

	@Override
	public void integrate(Metadata metadata, BootstrapContext bootstrapContext, SessionFactoryImplementor sessionFactory) {
		if ( !( sessionFactory.getJdbcServices().getDialect() instanceof PineconeDialect dialect ) ) {
			return;
		}
		validate( metadata, dialect );
		final PineconeIndexMetrics indexMetrics =
				sessionFactory.getServiceRegistry().requireService( PineconeIndexMetrics.class );
		// The tables by the name of the index that they are mapped to
		final Map<String, Table> indexTables = new HashMap<>();
		for ( Namespace namespace : metadata.getDatabase().getNamespaces() ) {
			for ( Table table : namespace.getTables() ) {
				if ( !table.isPhysicalTable() ) {
					continue;
				}
				final String indexName = PineconeTableExporter.indexName( table, metadata );
				final Table existingTable = indexTables.put( indexName, table );
				if ( existingTable != null ) {
					throw new MappingException( "The tables [" + existingTable.getName() + "] and [" + table.getName()
							+ "] are both mapped to the Pinecone index [" + indexName + "]" );
				}
				final String metric = PineconeTableExporter.space( table, metadata );
				// A statement refers to a table by its name as it is rendered
				final Identifier identifier = table.getNameIdentifier();
				indexMetrics.register( identifier.getText(), indexName, metric );
				indexMetrics.register( identifier.render( dialect ), indexName, metric );
				indexMetrics.register( table.getQualifiedTableName().getTableName().toString(), indexName, metric );
			}
		}
	}

	private static void validate(Metadata metadata, PineconeDialect dialect) {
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
							+ "], but Pinecone does not support names that start with '#' or '$'" );
				}
			}
			// An index has one slot for a dense vector and one for a sparse vector
			String vectorColumnName = null;
			String sparseColumnName = null;
			for ( Column column : table.getColumns() ) {
				final int sqlTypeCode = column.getSqlTypeCode( metadata );
				if ( !PineconeSqlAstTranslator.isVector( sqlTypeCode ) ) {
					continue;
				}
				final String columnName = column.getText( dialect );
				final boolean sparse = PineconeSqlAstTranslator.isSparseVector( sqlTypeCode );
				final String existingColumnName = sparse ? sparseColumnName : vectorColumnName;
				if ( existingColumnName != null ) {
					throw new MappingException( "Table [" + table.getName() + "] has multiple " + ( sparse ? "sparse " : "" )
							+ "vector columns [" + existingColumnName + ", " + columnName + "], but Pinecone only supports "
							+ "a single dense vector column and a single sparse vector column per table" );
				}
				if ( sparse ) {
					sparseColumnName = columnName;
				}
				else {
					vectorColumnName = columnName;
				}
			}
		}
	}
}
