/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

import java.util.List;

/**
 * An array of values, like an embedding or the elements of an <code>$in</code> filter.
 */
public record PineconeArrayValue(List<PineconeValue> elements) implements PineconeValue {

	public PineconeArrayValue(PineconeValue... elements) {
		this( List.of( elements ) );
	}
}
