/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * Deletes the records with the given ids and/or matching the filter.
 */
public final class PineconeDelete extends AbstractPineconeFilterableStatement implements PineconeStatementDefinition {

	public PineconeDelete() {
	}

	public PineconeDelete(String index) {
		super( index );
	}
}
