/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * Drops a collection, if it exists.
 */
public final class WeaviateDropCollection extends AbstractWeaviateCollectionStatement implements WeaviateStatementDefinition {

	public WeaviateDropCollection() {
	}

	public WeaviateDropCollection(String collection) {
		super( collection );
	}
}
