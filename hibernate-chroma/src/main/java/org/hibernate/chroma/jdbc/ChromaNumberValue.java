/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * A numeric value.
 */
public record ChromaNumberValue(Number value) implements ChromaValue {
}
