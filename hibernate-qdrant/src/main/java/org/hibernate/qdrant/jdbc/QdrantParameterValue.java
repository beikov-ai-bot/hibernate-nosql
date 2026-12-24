/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * A parameter marker, which has the JSON form <code>{"$p": index}</code>.
 *
 * @param index The zero-based parameter index
 */
public record QdrantParameterValue(int index) implements QdrantValue {
}
