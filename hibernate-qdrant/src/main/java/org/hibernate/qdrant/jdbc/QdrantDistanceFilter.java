/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * A restriction on the distance of a nearest neighbor search, which is applied by the driver on the search result.
 * An upper bound in terms of "closer" is also passed to Qdrant as score threshold.
 *
 * @param operator One of {@link QdrantOperator#EQ}, {@link QdrantOperator#NE}, {@link QdrantOperator#GT}, {@link QdrantOperator#GTE},
 * {@link QdrantOperator#LT} or {@link QdrantOperator#LTE}
 * @param value The value to compare the distance against
 */
public record QdrantDistanceFilter(QdrantOperator operator, QdrantValue value) {
}
