/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

/**
 * A string value.
 */
public record QdrantStringValue(String value) implements QdrantValue {
}
