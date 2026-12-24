/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * The definition of a statement that is sent to Qdrant.
 * Since Qdrant has no query language, the JSON serialized form of a definition,
 * as produced by {@link QdrantJsonHelper#serializeDefinition(QdrantStatementDefinition)},
 * is what gets passed as "SQL" to the JDBC driver. The <code>type</code> member of the JSON object
 * tells the kind of statement.
 * <p>
 * Values are modeled as {@link QdrantValue}. A parameter is a {@link QdrantParameterValue}, which is represented
 * as JSON object of the form <code>{"$p": 0}</code>, where the number is the zero-based parameter index.
 * <p>
 * The fields of a point are addressed by name. The id of a point has the reserved name
 * {@value QdrantJsonHelper#ID_KEY}, a named vector is addressed by its name with the prefix
 * {@value QdrantJsonHelper#VECTOR_FIELD_PREFIX} and all other names refer to payload keys.
 */
public sealed interface QdrantStatementDefinition
		permits QdrantCreateCollection, QdrantDropCollection, QdrantTruncateCollection, QdrantAdd, QdrantUpsert,
				QdrantUpdate, QdrantDelete, QdrantGet, QdrantQuery {

	/**
	 * The name of the collection this statement operates on.
	 */
	String getCollection();

	/**
	 * The number of parameters this statement refers to.
	 */
	int parameterCount();
}
