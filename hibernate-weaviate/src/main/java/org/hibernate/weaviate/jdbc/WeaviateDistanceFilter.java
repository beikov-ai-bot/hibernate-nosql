/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * A restriction on the distance of a nearest neighbor search, which is applied by the driver on the search result.
 * An upper bound in terms of "closer" is also passed to Weaviate as score threshold.
 *
 * @param operator One of {@link WeaviateOperator#EQ}, {@link WeaviateOperator#NE}, {@link WeaviateOperator#GT}, {@link WeaviateOperator#GTE},
 * {@link WeaviateOperator#LT} or {@link WeaviateOperator#LTE}
 * @param value The value to compare the distance against
 */
public record WeaviateDistanceFilter(WeaviateOperator operator, WeaviateValue value) {
}
