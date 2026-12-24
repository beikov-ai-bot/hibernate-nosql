/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * Creates points, or replaces the points that already exist.
 */
public final class QdrantUpsert extends AbstractQdrantAdd implements QdrantStatementDefinition {

	public QdrantUpsert() {
	}

	public QdrantUpsert(String collection) {
		super( collection );
	}
}
