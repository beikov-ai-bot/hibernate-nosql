/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

/**
 * Configuration settings for Qdrant.
 */
public interface QdrantSettings {

	/**
	 * Qdrant normalizes the float vectors that use the <code>cosine</code> metric when storing them,
	 * so reading such a vector produces the normalized vector instead of the vector that was stored.
	 * If this is <code>true</code>, the original data of every such vector column is additionally stored
	 * in the payload of a point, under a key that is the column name, and the vector column is read from there.
	 * <p>
	 * The default value is <code>false</code>.
	 */
	String RETAIN_ORIGINAL_VECTORS = "hibernate.nosql.qdrant.retain_original_vectors";
}
