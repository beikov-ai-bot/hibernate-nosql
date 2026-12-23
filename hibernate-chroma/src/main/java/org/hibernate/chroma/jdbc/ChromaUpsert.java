/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * Creates records, or updates the records that already exist.
 * Like for {@link ChromaUpdate}, the metadata of an existing record is merged.
 */
public final class ChromaUpsert extends AbstractChromaAdd implements ChromaStatementDefinition {

	public ChromaUpsert() {
	}

	public ChromaUpsert(String collection) {
		super( collection );
	}
}
