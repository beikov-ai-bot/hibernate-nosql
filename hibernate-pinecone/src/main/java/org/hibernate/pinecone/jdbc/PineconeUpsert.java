/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * Creates records, or replaces the records that already exist.
 * Unlike for {@link PineconeUpdate}, the metadata of an existing record is not retained.
 */
public final class PineconeUpsert extends AbstractPineconeAdd implements PineconeStatementDefinition {

	public PineconeUpsert() {
	}

	public PineconeUpsert(String index) {
		super( index );
	}
}
