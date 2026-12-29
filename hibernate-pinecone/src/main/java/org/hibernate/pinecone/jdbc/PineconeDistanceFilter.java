/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * A restriction on the distance of a nearest neighbor search, which is applied by the driver on the search result,
 * since Pinecone has no way to restrict the distance on the server.
 *
 * @param operator One of {@link PineconeOperator#EQ}, {@link PineconeOperator#NE}, {@link PineconeOperator#GT}, {@link PineconeOperator#GTE},
 * {@link PineconeOperator#LT} or {@link PineconeOperator#LTE}
 * @param value The value to compare the distance against
 */
public record PineconeDistanceFilter(PineconeOperator operator, PineconeValue value) {
}
