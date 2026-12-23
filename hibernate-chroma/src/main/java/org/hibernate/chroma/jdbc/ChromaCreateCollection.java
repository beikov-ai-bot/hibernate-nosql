/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * Creates a collection.
 */
public final class ChromaCreateCollection extends AbstractChromaCollectionStatement implements ChromaStatementDefinition {

	private String space;

	public ChromaCreateCollection() {
	}

	public ChromaCreateCollection(String collection) {
		super( collection );
	}

	/**
	 * The distance metric of the collection to create: <code>l2</code>, <code>cosine</code> or <code>ip</code>.
	 */
	public String getSpace() {
		return space;
	}

	public void setSpace(String space) {
		this.space = space;
	}
}
