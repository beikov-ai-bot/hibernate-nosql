/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.internal;

import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.Table;
import org.hibernate.qdrant.QdrantDialect;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Validates that the mapping can be represented in Qdrant, and tells the {@link QdrantVectorColumns} service
 * of a session factory which distance metric the vector columns use and which of them Qdrant normalizes,
 * since that is only known to the boot model.
 * <p>
 * The mapping is validated here rather than in an {@link org.hibernate.boot.spi.AdditionalMappingContributor},
 * since the entities that such a contributor adds, like the Jakarta NoSQL entities, are only bound
 * after all contributors ran.
 */
public class QdrantIntegrator implements Integrator {

	@Override
	public void integrate(Metadata metadata, BootstrapContext bootstrapContext, SessionFactoryImplementor sessionFactory) {
		if ( !( sessionFactory.getJdbcServices().getDialect() instanceof QdrantDialect ) ) {
			return;
		}
		validate( metadata );
		final QdrantVectorColumns vectorColumns =
				sessionFactory.getServiceRegistry().requireService( QdrantVectorColumns.class );
		for ( Namespace namespace : metadata.getDatabase().getNamespaces() ) {
			for ( Table table : namespace.getTables() ) {
				if ( !table.isPhysicalTable() ) {
					continue;
				}
				final Map<String, String> vectorMetrics = QdrantTableExporter.vectorMetrics( table, metadata );
				final Set<String> normalizedVectorColumns =
						QdrantTableExporter.normalizedVectorColumns( table, metadata, vectorMetrics );
				vectorColumns.register( QdrantTableExporter.collectionName( table ), vectorMetrics, normalizedVectorColumns );
			}
		}
	}

	private static void validate(Metadata metadata) {
		final Set<Table> tables = new HashSet<>();
		for ( PersistentClass entityBinding : metadata.getEntityBindings() ) {
			if ( entityBinding instanceof RootClass rootClass ) {
				validateIdentifier( rootClass );
			}
			final Table table = entityBinding.getTable();
			if ( !tables.add( table ) ) {
				continue;
			}
			for ( Column column : table.getColumns() ) {
				final String columnName = column.getName();
				if ( columnName.startsWith( "#" ) || columnName.startsWith( "$" )
						|| columnName.indexOf( '.' ) != -1 || columnName.indexOf( '[' ) != -1
						|| columnName.indexOf( '"' ) != -1 ) {
					// A payload key is a path, in which these characters refer to nested values
					throw new MappingException( "Table [" + table.getName() + "] has the column [" + columnName
							+ "], but Qdrant does not support names that start with '#' or '$' or that contain '.', '[' or '\"'" );
				}
			}
		}
	}

	private static void validateIdentifier(RootClass rootClass) {
		if ( rootClass.getIdentifier() == null || rootClass.getIdentifier().getColumnSpan() != 1 ) {
			// Composite ids are rejected when a statement is translated
			return;
		}
		final Class<?> idClass = rootClass.getIdentifier().getType().getReturnedClass();
		if ( idClass != UUID.class && idClass != Long.class && idClass != long.class
				&& idClass != Integer.class && idClass != int.class
				&& idClass != Short.class && idClass != short.class
				&& idClass != Byte.class && idClass != byte.class ) {
			// The id of a point is either an unsigned 64-bit integer or a UUID. Other ids could only be supported
			// by deriving a point id from them, which is not safe
			throw new MappingException( "Entity [" + rootClass.getEntityName() + "] has an id of type ["
					+ idClass.getName() + "], but Qdrant only supports non-negative integer ids and UUID ids" );
		}
	}
}
