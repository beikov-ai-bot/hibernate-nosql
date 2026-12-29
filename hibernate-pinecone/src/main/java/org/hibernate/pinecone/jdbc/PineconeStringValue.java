/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * A string value.
 */
public record PineconeStringValue(String value) implements PineconeValue {
}
