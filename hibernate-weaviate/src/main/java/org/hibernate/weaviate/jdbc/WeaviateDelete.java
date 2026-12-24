/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * Deletes the records with the given ids and/or matching the filter.
 */
public final class WeaviateDelete extends AbstractWeaviateFilterableStatement implements WeaviateStatementDefinition {

	public WeaviateDelete() {
	}

	public WeaviateDelete(String collection) {
		super( collection );
	}
}
