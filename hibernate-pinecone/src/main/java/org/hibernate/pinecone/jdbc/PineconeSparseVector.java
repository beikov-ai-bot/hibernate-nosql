/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * A sparse vector, which only consists of the dimensions that have a value.
 * The driver accepts it as parameter value for a sparse vector and returns it for a field that is a sparse vector.
 *
 * @param indices The indices of the dimensions that have a value
 * @param values The values of these dimensions, in the order of the indices
 */
public record PineconeSparseVector(int[] indices, float[] values) {
}
