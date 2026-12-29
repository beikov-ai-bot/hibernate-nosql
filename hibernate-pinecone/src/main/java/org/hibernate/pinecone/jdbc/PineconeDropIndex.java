/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * Drops an index, if it exists.
 */
public final class PineconeDropIndex extends AbstractPineconeIndexStatement implements PineconeStatementDefinition {

	public PineconeDropIndex() {
	}

	public PineconeDropIndex(String index) {
		super( index );
	}
}
