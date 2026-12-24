/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * Deletes the records with the given ids and/or matching the filter.
 */
public final class QdrantDelete extends AbstractQdrantFilterableStatement implements QdrantStatementDefinition {

	public QdrantDelete() {
	}

	public QdrantDelete(String collection) {
		super( collection );
	}
}
