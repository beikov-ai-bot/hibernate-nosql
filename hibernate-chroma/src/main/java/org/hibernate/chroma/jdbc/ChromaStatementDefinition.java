/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * The definition of a statement that is sent to Chroma.
 * Since Chroma has no query language, the JSON serialized form of a definition,
 * as produced by {@link ChromaJsonHelper#serializeDefinition(ChromaStatementDefinition)},
 * is what gets passed as "SQL" to the JDBC driver. The <code>type</code> member of the JSON object
 * tells the kind of statement.
 * <p>
 * Values are modeled as {@link ChromaValue}. A parameter is a {@link ChromaParameterValue}, which is represented
 * as JSON object of the form <code>{"$p": 0}</code>, where the number is the zero-based parameter index.
 * <p>
 * The fields of a record are addressed by name. The fixed parts of a Chroma record have the reserved names
 * {@value ChromaJsonHelper#ID_KEY}, {@value ChromaJsonHelper#EMBEDDING_KEY} and {@value ChromaJsonHelper#DOCUMENT_KEY}.
 * All other names refer to entries of the Chroma metadata.
 */
public sealed interface ChromaStatementDefinition
		permits ChromaCreateCollection, ChromaDropCollection, ChromaTruncateCollection, ChromaAdd, ChromaUpsert,
				ChromaUpdate, ChromaDelete, ChromaGet, ChromaQuery {

	/**
	 * The name of the collection this statement operates on.
	 */
	String getCollection();

	/**
	 * The number of parameters this statement refers to.
	 */
	int parameterCount();
}
