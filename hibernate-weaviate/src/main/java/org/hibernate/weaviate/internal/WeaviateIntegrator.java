/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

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
import org.hibernate.weaviate.WeaviateDialect;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Validates that the mapping can be represented in Weaviate, and tells the {@link WeaviateVectorColumns} service
 * of a session factory which distance metric the vector columns use, since that is only known to the boot model.
 * <p>
 * The mapping is validated here rather than in an {@link org.hibernate.boot.spi.AdditionalMappingContributor},
 * since the entities that such a contributor adds, like the Jakarta NoSQL entities, are only bound
 * after all contributors ran.
 */
public class WeaviateIntegrator implements Integrator {

	@Override
	public void integrate(Metadata metadata, BootstrapContext bootstrapContext, SessionFactoryImplementor sessionFactory) {
		if ( !( sessionFactory.getJdbcServices().getDialect() instanceof WeaviateDialect ) ) {
			return;
		}
		validate( metadata );
		final WeaviateVectorColumns vectorColumns =
				sessionFactory.getServiceRegistry().requireService( WeaviateVectorColumns.class );
		for ( Namespace namespace : metadata.getDatabase().getNamespaces() ) {
			for ( Table table : namespace.getTables() ) {
				if ( !table.isPhysicalTable() ) {
					continue;
				}
				vectorColumns.register(
						WeaviateTableExporter.collectionName( table ),
						WeaviateTableExporter.vectorMetrics( table, metadata )
				);
			}
		}
	}

	private static void validate(Metadata metadata) {
		final Set<Table> tables = new HashSet<>();
		// Weaviate capitalizes the first letter of a collection name
		final Map<String, String> collectionNames = new HashMap<>();
		for ( PersistentClass entityBinding : metadata.getEntityBindings() ) {
			if ( entityBinding instanceof RootClass rootClass ) {
				validateIdentifier( rootClass );
			}
			final Table table = entityBinding.getTable();
			if ( !tables.add( table ) ) {
				continue;
			}
			final String tableName = table.getName();
			final String existingTableName = collectionNames.put( capitalize( tableName ), tableName );
			if ( existingTableName != null && !existingTableName.equals( tableName ) ) {
				throw new MappingException( "The tables [" + existingTableName + "] and [" + tableName
						+ "] only differ in the case of the first letter, which Weaviate capitalizes" );
			}
			final Column idColumn = table.getPrimaryKey() != null && table.getPrimaryKey().getColumnSpan() == 1
					? table.getPrimaryKey().getColumn( 0 )
					: null;
			// Weaviate lowercases the first letter of a property name
			final Map<String, String> propertyNames = new HashMap<>();
			for ( Column column : table.getColumns() ) {
				final String columnName = column.getName();
				if ( !WeaviateTableExporter.NAME_PATTERN.matcher( columnName ).matches() || columnName.length() > 231 ) {
					throw new MappingException( "Table [" + tableName + "] has the column [" + columnName
							+ "], but Weaviate only supports names of 1-231 letters, digits and underscores that don't start with a digit" );
				}
				if ( column == idColumn ) {
					continue;
				}
				final String propertyName = uncapitalize( columnName );
				if ( propertyName.equals( "id" ) || propertyName.equals( "_id" ) || propertyName.equals( "_additional" ) ) {
					throw new MappingException( "Table [" + tableName + "] has the column [" + columnName
							+ "], which is not the primary key, but Weaviate reserves the names id, _id and _additional" );
				}
				final String existingColumnName = propertyNames.put( propertyName, columnName );
				if ( existingColumnName != null ) {
					throw new MappingException( "Table [" + tableName + "] has the columns [" + existingColumnName
							+ "] and [" + columnName + "], which only differ in the case of the first letter, which Weaviate lowercases" );
				}
			}
		}
	}

	private static String capitalize(String name) {
		return name.isEmpty() ? name : Character.toUpperCase( name.charAt( 0 ) ) + name.substring( 1 );
	}

	private static String uncapitalize(String name) {
		return name.isEmpty() ? name : Character.toLowerCase( name.charAt( 0 ) ) + name.substring( 1 );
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
			// The id of an object is a UUID, which can also represent an integer. Other ids could only be supported
			// by deriving a UUID from them, which is not safe
			throw new MappingException( "Entity [" + rootClass.getEntityName() + "] has an id of type ["
					+ idClass.getName() + "], but Weaviate only supports integer ids and UUID ids" );
		}
	}
}
