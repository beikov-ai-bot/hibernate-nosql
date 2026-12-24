/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * An explicit {@code null} value, which has the JSON form <code>{"$null": true}</code>,
 * because {@code null} object members are omitted when serializing a statement.
 */
public record WeaviateNullValue() implements WeaviateValue {
}
