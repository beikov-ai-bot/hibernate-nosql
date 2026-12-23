/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * Creates records.
 */
public final class ChromaAdd extends AbstractChromaAdd implements ChromaStatementDefinition {

	public ChromaAdd() {
	}

	public ChromaAdd(String collection) {
		super( collection );
	}
}
