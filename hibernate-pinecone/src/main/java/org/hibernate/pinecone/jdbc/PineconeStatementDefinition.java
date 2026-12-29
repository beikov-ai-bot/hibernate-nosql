/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * The definition of a statement that is sent to Pinecone.
 * Since Pinecone has no query language, the JSON serialized form of a definition,
 * as produced by {@link PineconeJsonHelper#serializeDefinition(PineconeStatementDefinition)},
 * is what gets passed as "SQL" to the JDBC driver. The <code>type</code> member of the JSON object
 * tells the kind of statement.
 * <p>
 * Values are modeled as {@link PineconeValue}. A parameter is a {@link PineconeParameterValue}, which is represented
 * as JSON object of the form <code>{"$p": 0}</code>, where the number is the zero-based parameter index.
 * <p>
 * The fields of a record are addressed by name. The fixed parts of a Pinecone record have the reserved names
 * {@value PineconeJsonHelper#ID_KEY} and {@value PineconeJsonHelper#EMBEDDING_KEY}.
 * All other names refer to entries of the Pinecone metadata.
 */
public sealed interface PineconeStatementDefinition
		permits PineconeCreateIndex, PineconeDropIndex, PineconeTruncateIndex, PineconeAdd, PineconeUpsert,
				PineconeUpdate, PineconeDelete, PineconeGet, PineconeQuery {

	/**
	 * The name of the index this statement operates on.
	 */
	String getIndex();

	/**
	 * The number of parameters this statement refers to.
	 */
	int parameterCount();
}
