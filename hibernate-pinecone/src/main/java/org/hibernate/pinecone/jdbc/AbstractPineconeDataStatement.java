/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * A statement that operates on the records of an index.
 */
public abstract class AbstractPineconeDataStatement extends AbstractPineconeIndexStatement {

	private int parameterCount;

	public AbstractPineconeDataStatement() {
	}

	public AbstractPineconeDataStatement(String index) {
		super( index );
	}

	protected AbstractPineconeDataStatement(AbstractPineconeDataStatement original) {
		super( original.getIndex() );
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
