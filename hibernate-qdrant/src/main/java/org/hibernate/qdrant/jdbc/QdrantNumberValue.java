/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * A numeric value.
 */
public record QdrantNumberValue(Number value) implements QdrantValue {
}
