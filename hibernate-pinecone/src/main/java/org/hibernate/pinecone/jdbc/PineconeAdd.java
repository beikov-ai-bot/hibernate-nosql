/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * Creates records.
 */
public final class PineconeAdd extends AbstractPineconeAdd implements PineconeStatementDefinition {

	public PineconeAdd() {
	}

	public PineconeAdd(String index) {
		super( index );
	}
}
