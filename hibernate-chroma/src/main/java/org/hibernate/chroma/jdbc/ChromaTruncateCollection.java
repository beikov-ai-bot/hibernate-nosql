/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * Deletes all records of a collection.
 */
public final class ChromaTruncateCollection extends AbstractChromaCollectionStatement implements ChromaStatementDefinition {

	public ChromaTruncateCollection() {
	}

	public ChromaTruncateCollection(String collection) {
		super( collection );
	}
}
