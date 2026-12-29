/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

public abstract class AbstractPineconeIndexStatement {

	private String index;

	public AbstractPineconeIndexStatement() {
	}

	public AbstractPineconeIndexStatement(String index) {
		this.index = index;
	}

	/**
	 * The name of the index this statement operates on.
	 */
	public String getIndex() {
		return index;
	}

	public void setIndex(String index) {
		this.index = index;
	}

	public int parameterCount() {
		return 0;
	}
}
