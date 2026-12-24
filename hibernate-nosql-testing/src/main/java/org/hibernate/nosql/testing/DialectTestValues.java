/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.nosql.testing;

import org.hibernate.testing.orm.junit.DialectContext;
import org.hibernate.weaviate.WeaviateDialect;

/**
 * Values for test data that depend on what the datastore under test can represent.
 */
public final class DialectTestValues {

	// Weaviate transfers an integer as 64-bit float, so it only represents integers up to 2^53 exactly
	private static final long MAX_EXACT_DOUBLE_INTEGER = 1L << 53;

	private DialectTestValues() {
	}

	/**
	 * The smallest long that the datastore under test can store.
	 */
	public static long minLong() {
		return DialectContext.getDialect() instanceof WeaviateDialect ? -MAX_EXACT_DOUBLE_INTEGER : Long.MIN_VALUE;
	}

	/**
	 * The biggest long that the datastore under test can store.
	 */
	public static long maxLong() {
		return DialectContext.getDialect() instanceof WeaviateDialect ? MAX_EXACT_DOUBLE_INTEGER : Long.MAX_VALUE;
	}

	/**
	 * The smallest binary data that the datastore under test can store.
	 */
	public static byte[] minBytes() {
		// Weaviate can't store empty binary data
		return DialectContext.getDialect() instanceof WeaviateDialect ? new byte[] { 0 } : new byte[0];
	}
}
