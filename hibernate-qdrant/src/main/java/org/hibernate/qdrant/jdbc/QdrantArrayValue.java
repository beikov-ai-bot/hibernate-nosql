/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

import java.util.List;

/**
 * An array of values, like a vector or the elements of an <code>any</code> match.
 */
public record QdrantArrayValue(List<QdrantValue> elements) implements QdrantValue {

	public QdrantArrayValue(QdrantValue... elements) {
		this( List.of( elements ) );
	}
}
