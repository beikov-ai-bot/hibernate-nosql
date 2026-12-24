/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.milvus.internal;

import org.hibernate.MappingException;
import org.hibernate.dialect.Dialect;
import org.hibernate.mapping.Column;
import org.hibernate.tool.schema.extract.spi.ColumnTypeInformation;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeConstructor;
import org.hibernate.type.spi.TypeConfiguration;

public class MilvusSparseFloat32VectorJdbcTypeConstructor implements JdbcTypeConstructor {

	@Override
	public JdbcType resolveType(
			TypeConfiguration typeConfiguration,
			Dialect dialect,
			JdbcType elementType,
			ColumnTypeInformation columnTypeInformation) {
		final Column column = (Column) columnTypeInformation;
		final Integer size = column.getArrayLength();
		if ( size == null ) {
			throw new MappingException( "The sparse vector column [" + column.getName()
					+ "] has no length. Milvus does not store the number of dimensions of a sparse vector,"
					+ " so specify it via @Array(length = ...)" );
		}
		return new MilvusSparseFloat32VectorJdbcType(
				typeConfiguration.getJdbcTypeRegistry().getDescriptor( SqlTypes.FLOAT ),
				size
		);
	}

	@Override
	public int getDefaultSqlTypeCode() {
		return SqlTypes.SPARSE_VECTOR_FLOAT32;
	}
}
