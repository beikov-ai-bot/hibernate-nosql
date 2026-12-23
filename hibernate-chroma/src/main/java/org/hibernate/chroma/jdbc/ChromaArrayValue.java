/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

import java.util.List;

/**
 * An array of values, like an embedding or the elements of an <code>$in</code> filter.
 */
public record ChromaArrayValue(List<ChromaValue> elements) implements ChromaValue {

	public ChromaArrayValue(ChromaValue... elements) {
		this( List.of( elements ) );
	}
}
