/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

import java.util.List;

/**
 * An array of values, like a vector or the elements of an <code>any</code> match.
 */
public record WeaviateArrayValue(List<WeaviateValue> elements) implements WeaviateValue {

	public WeaviateArrayValue(WeaviateValue... elements) {
		this( List.of( elements ) );
	}
}
