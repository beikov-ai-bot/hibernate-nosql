/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

public abstract class AbstractWeaviateCollectionStatement {

	private String collection;

	public AbstractWeaviateCollectionStatement() {
	}

	public AbstractWeaviateCollectionStatement(String collection) {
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
