/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * Drops a collection, if it exists.
 */
public final class QdrantDropCollection extends AbstractQdrantCollectionStatement implements QdrantStatementDefinition {

	public QdrantDropCollection() {
	}

	public QdrantDropCollection(String collection) {
		super( collection );
	}
}
