/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * Deletes all records of an index.
 */
public final class PineconeTruncateIndex extends AbstractPineconeIndexStatement implements PineconeStatementDefinition {

	public PineconeTruncateIndex() {
	}

	public PineconeTruncateIndex(String index) {
		super( index );
	}
}
