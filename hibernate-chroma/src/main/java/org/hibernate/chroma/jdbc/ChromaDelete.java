/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * Deletes the records with the given ids and/or matching the filter.
 */
public final class ChromaDelete extends AbstractChromaFilterableStatement implements ChromaStatementDefinition {

	public ChromaDelete() {
	}

	public ChromaDelete(String collection) {
		super( collection );
	}
}
