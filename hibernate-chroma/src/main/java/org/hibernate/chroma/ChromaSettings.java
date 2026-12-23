/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma;

/**
 * Configuration settings for Chroma.
 */
public interface ChromaSettings {

	/**
	 * Chroma requires an embedding for every record.
	 * By enabling this setting, a vector of the form <code>[0, 0]</code> is added as embedding on insert
	 * for entities that do not map a vector column.
	 * <p>
	 * The default value is {@code false}.
	 */
	String ADD_MISSING_VECTOR_FIELD = "hibernate.nosql.chroma.add_missing_vector_field";
}
