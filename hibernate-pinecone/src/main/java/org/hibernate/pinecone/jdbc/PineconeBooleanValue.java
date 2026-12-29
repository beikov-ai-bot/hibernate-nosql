/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * A boolean value.
 */
public record PineconeBooleanValue(boolean value) implements PineconeValue {
}
