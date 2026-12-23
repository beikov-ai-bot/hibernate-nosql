/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * A restriction on the distance of a nearest neighbor search, which is applied by the driver on the search result,
 * since Chroma has no way to restrict the distance on the server.
 *
 * @param operator One of {@link ChromaOperator#EQ}, {@link ChromaOperator#NE}, {@link ChromaOperator#GT}, {@link ChromaOperator#GTE},
 * {@link ChromaOperator#LT} or {@link ChromaOperator#LTE}
 * @param value The value to compare the distance against
 */
public record ChromaDistanceFilter(ChromaOperator operator, ChromaValue value) {
}
