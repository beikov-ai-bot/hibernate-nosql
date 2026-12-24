/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * A numeric value.
 */
public record WeaviateNumberValue(Number value) implements WeaviateValue {
}
