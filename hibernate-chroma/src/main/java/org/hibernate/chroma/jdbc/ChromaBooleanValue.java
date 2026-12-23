/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * A boolean value.
 */
public record ChromaBooleanValue(boolean value) implements ChromaValue {
}
