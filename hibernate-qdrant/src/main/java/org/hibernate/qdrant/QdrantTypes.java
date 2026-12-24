/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

import org.hibernate.type.SqlTypes;

/**
 * The type codes of the types that are specific to Qdrant, in addition to the ones that {@link SqlTypes} defines.
 * A type code is assigned to an attribute through {@link org.hibernate.annotations.JdbcTypeCode}.
 * <p>
 * The type codes are beyond the ranges of the type codes that {@link java.sql.Types} and {@link SqlTypes} use.
 */
public final class QdrantTypes {

	/**
	 * A dense vector that stores every dimension as an unsigned 8-bit integer, i.e. a value from 0 to 255.
	 * <p>
	 * The Java type of such a vector is <code>byte[]</code>, of which every byte is interpreted as unsigned value.
	 * So the value 255 is represented as <code>(byte) 255</code>, which is -1 for Java,
	 * and {@link Byte#toUnsignedInt(byte)} produces the value of a dimension.
	 * Use {@link SqlTypes#VECTOR_FLOAT32} for vectors of signed values instead.
	 */
	public static final int VECTOR_UINT8 = 30_000;

	private QdrantTypes() {
	}
}
