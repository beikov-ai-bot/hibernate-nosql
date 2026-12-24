/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;


/**
 * A statement that operates on the objects of a collection.
 */
public abstract class AbstractWeaviateDataStatement extends AbstractWeaviateCollectionStatement {

	private int parameterCount;

	public AbstractWeaviateDataStatement() {
	}

	public AbstractWeaviateDataStatement(String collection) {
		super( collection );
	}

	protected AbstractWeaviateDataStatement(AbstractWeaviateDataStatement original) {
		super( original.getCollection() );
		this.parameterCount = original.parameterCount;
	}

	@Override
	public int parameterCount() {
		return parameterCount;
	}

	public void setParameterCount(int parameterCount) {
		this.parameterCount = parameterCount;
	}
}
