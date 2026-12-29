/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * Retrieves records by id and/or filter.
 */
public final class PineconeGet extends AbstractPineconeQuery implements PineconeStatementDefinition {

	public PineconeGet() {
	}

	public PineconeGet(String index) {
		super( index );
	}
}
