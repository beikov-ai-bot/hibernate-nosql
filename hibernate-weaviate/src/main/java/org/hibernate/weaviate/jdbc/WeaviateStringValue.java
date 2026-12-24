/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * A string value.
 */
public record WeaviateStringValue(String value) implements WeaviateValue {
}
