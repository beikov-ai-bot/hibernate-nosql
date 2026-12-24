/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * Deletes all records of a collection.
 */
public final class WeaviateTruncateCollection extends AbstractWeaviateCollectionStatement implements WeaviateStatementDefinition {

	public WeaviateTruncateCollection() {
	}

	public WeaviateTruncateCollection(String collection) {
		super( collection );
	}
}
