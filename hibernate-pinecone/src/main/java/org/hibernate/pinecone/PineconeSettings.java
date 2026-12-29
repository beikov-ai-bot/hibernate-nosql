/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone;

/**
 * Configuration settings for Pinecone.
 */
public interface PineconeSettings {

	/**
	 * Pinecone requires a vector for every record.
	 * By enabling this setting, an index with a vector of two dimensions is created for entities
	 * that do not map a vector column, and the vector <code>[1, 0]</code> is stored on insert.
	 * <p>
	 * The default value is {@code false}.
	 */
	String ADD_MISSING_VECTOR_FIELD = "hibernate.nosql.pinecone.add_missing_vector_field";

	/**
	 * A table is mapped to a Pinecone index, the name of which may only consist of lowercase letters, digits
	 * and <code>-</code>. By enabling this setting, a table name that is not quoted is normalized
	 * to an index name by lowercasing it and replacing every <code>_</code> with <code>-</code>.
	 * A quoted table name is never changed. A name that is not a valid index name is rejected during boot.
	 * <p>
	 * The default value is {@code false}.
	 */
	String NORMALIZE_TABLE_NAMES = "hibernate.nosql.pinecone.normalize_table_names";
}
