/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;


/**
 * A statement that operates on the points of a collection.
 */
public abstract class AbstractQdrantDataStatement extends AbstractQdrantCollectionStatement {

	private int parameterCount;

	public AbstractQdrantDataStatement() {
	}

	public AbstractQdrantDataStatement(String collection) {
		super( collection );
	}

	protected AbstractQdrantDataStatement(AbstractQdrantDataStatement original) {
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
