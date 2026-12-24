/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

public abstract class AbstractQdrantCollectionStatement {

	private String collection;

	public AbstractQdrantCollectionStatement() {
	}

	public AbstractQdrantCollectionStatement(String collection) {
		this.collection = collection;
	}

	/**
	 * The name of the collection this statement operates on.
	 */
	public String getCollection() {
		return collection;
	}

	public void setCollection(String collection) {
		this.collection = collection;
	}

	public int parameterCount() {
		return 0;
	}
}
