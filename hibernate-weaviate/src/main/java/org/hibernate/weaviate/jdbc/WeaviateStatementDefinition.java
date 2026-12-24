/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * The definition of a statement that is sent to Weaviate.
 * Since Weaviate has no query language, the JSON serialized form of a definition,
 * as produced by {@link WeaviateJsonHelper#serializeDefinition(WeaviateStatementDefinition)},
 * is what gets passed as "SQL" to the JDBC driver. The <code>type</code> member of the JSON object
 * tells the kind of statement.
 * <p>
 * Values are modeled as {@link WeaviateValue}. A parameter is a {@link WeaviateParameterValue}, which is represented
 * as JSON object of the form <code>{"$p": 0}</code>, where the number is the zero-based parameter index.
 * <p>
 * The fields of an object are addressed by name. The id of an object has the reserved name
 * {@value WeaviateJsonHelper#ID_KEY}, a named vector is addressed by its name with the prefix
 * {@value WeaviateJsonHelper#VECTOR_FIELD_PREFIX} and all other names refer to properties.
 * <p>
 * Weaviate capitalizes the first letter of a collection name and lowercases the first letter of a property name,
 * so the driver does the same with the names of a statement.
 */
public sealed interface WeaviateStatementDefinition
		permits WeaviateCreateCollection, WeaviateDropCollection, WeaviateTruncateCollection, WeaviateAdd,
				WeaviateUpdate, WeaviateDelete, WeaviateGet, WeaviateQuery {

	/**
	 * The name of the collection this statement operates on.
	 */
	String getCollection();

	/**
	 * The number of parameters this statement refers to.
	 */
	int parameterCount();
}
