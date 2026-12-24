/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * A boolean value.
 */
public record QdrantBooleanValue(boolean value) implements QdrantValue {
}
