/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * Drops a collection, if it exists.
 */
public final class ChromaDropCollection extends AbstractChromaCollectionStatement implements ChromaStatementDefinition {

	public ChromaDropCollection() {
	}

	public ChromaDropCollection(String collection) {
		super( collection );
	}
}
