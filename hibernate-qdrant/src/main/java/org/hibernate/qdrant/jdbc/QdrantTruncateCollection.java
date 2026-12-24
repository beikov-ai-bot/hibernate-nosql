/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * Deletes all records of a collection.
 */
public final class QdrantTruncateCollection extends AbstractQdrantCollectionStatement implements QdrantStatementDefinition {

	public QdrantTruncateCollection() {
	}

	public QdrantTruncateCollection(String collection) {
		super( collection );
	}
}
