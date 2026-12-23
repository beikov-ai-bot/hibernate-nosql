/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * Retrieves records by id and/or filter.
 */
public final class ChromaGet extends AbstractChromaQuery implements ChromaStatementDefinition {

	public ChromaGet() {
	}

	public ChromaGet(String collection) {
		super( collection );
	}
}
