/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * Creates points. A point with an id that already exists is left untouched.
 */
public final class QdrantAdd extends AbstractQdrantAdd implements QdrantStatementDefinition {

	public QdrantAdd() {
	}

	public QdrantAdd(String collection) {
		super( collection );
	}
}
