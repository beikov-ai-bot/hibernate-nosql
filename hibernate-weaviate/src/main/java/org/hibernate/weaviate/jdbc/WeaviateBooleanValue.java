/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * A boolean value.
 */
public record WeaviateBooleanValue(boolean value) implements WeaviateValue {
}
