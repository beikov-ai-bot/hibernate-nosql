/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * A string value.
 */
public record ChromaStringValue(String value) implements ChromaValue {
}
