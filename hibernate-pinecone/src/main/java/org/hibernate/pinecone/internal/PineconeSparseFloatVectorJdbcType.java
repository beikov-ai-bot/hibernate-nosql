/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import org.hibernate.MappingException;
import org.hibernate.dialect.Dialect;
import org.hibernate.mapping.Column;
import org.hibernate.pinecone.jdbc.PineconeSparseVector;
import org.hibernate.tool.schema.extract.spi.ColumnTypeInformation;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.BasicExtractor;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeConstructor;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.vector.SparseFloatVector;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * The type for {@link SqlTypes#SPARSE_VECTOR_FLOAT32}, which maps a {@link SparseFloatVector}
 * to the {@link PineconeSparseVector} that the driver works with.
 */
public class PineconeSparseFloatVectorJdbcType extends ArrayJdbcType {

	// Pinecone does not know the number of dimensions of a sparse vector, so it comes from the mapping.
	// It is only unknown for a type that is not the type of a column
	private final Integer size;

	public PineconeSparseFloatVectorJdbcType(JdbcType elementJdbcType, Integer size) {
		super( elementJdbcType );
		this.size = size;
	}

	@Override
	public int getDefaultSqlTypeCode() {
		return SqlTypes.SPARSE_VECTOR_FLOAT32;
	}

	@Override
	public JavaType<?> getRecommendedJavaType(Integer precision, Integer scale, TypeConfiguration typeConfiguration) {
		return typeConfiguration.getJavaTypeRegistry().resolveDescriptor( SparseFloatVector.class );
	}

	private SparseFloatVector toSparseFloatVector(Object value) throws SQLException {
		if ( value == null ) {
			return null;
		}
		if ( !( value instanceof PineconeSparseVector vector ) ) {
			throw new SQLException( "Expected a sparse vector, but got: " + value.getClass().getName() );
		}
		int vectorSize = size == null ? 0 : size;
		for ( int index : vector.indices() ) {
			// Without a size, or with values beyond it, the vector is as large as needed for its values
			vectorSize = Math.max( vectorSize, index + 1 );
		}
		return new SparseFloatVector( vectorSize, vector.indices(), vector.values() );
	}

	@Override
	public <X> ValueExtractor<X> getExtractor(JavaType<X> javaTypeDescriptor) {
		return new BasicExtractor<>( javaTypeDescriptor, this ) {
			@Override
			protected X doExtract(ResultSet rs, int paramIndex, WrapperOptions options) throws SQLException {
				return javaTypeDescriptor.wrap( toSparseFloatVector( rs.getObject( paramIndex ) ), options );
			}

			@Override
			protected X doExtract(CallableStatement statement, int index, WrapperOptions options) throws SQLException {
				return javaTypeDescriptor.wrap( toSparseFloatVector( statement.getObject( index ) ), options );
			}

			@Override
			protected X doExtract(CallableStatement statement, String name, WrapperOptions options) throws SQLException {
				return javaTypeDescriptor.wrap( toSparseFloatVector( statement.getObject( name ) ), options );
			}
		};
	}

	@Override
	public <X> ValueBinder<X> getBinder(final JavaType<X> javaTypeDescriptor) {
		return new BasicBinder<>( javaTypeDescriptor, this ) {

			@Override
			protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options) throws SQLException {
				st.setObject( index, getBindValue( value, options ) );
			}

			@Override
			protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
					throws SQLException {
				st.setObject( name, getBindValue( value, options ), java.sql.Types.ARRAY );
			}

			@Override
			public Object getBindValue(X value, WrapperOptions options) {
				final SparseFloatVector vector = javaTypeDescriptor.unwrap( value, SparseFloatVector.class, options );
				return vector == null ? null : new PineconeSparseVector( vector.indices(), vector.floats() );
			}
		};
	}

	/**
	 * Creates the type per column, since the number of dimensions is specific to a column.
	 */
	public static class Constructor implements JdbcTypeConstructor {

		public static final Constructor INSTANCE = new Constructor();

		@Override
		public JdbcType resolveType(
				TypeConfiguration typeConfiguration,
				Dialect dialect,
				JdbcType elementType,
				ColumnTypeInformation columnTypeInformation) {
			final Integer size;
			if ( columnTypeInformation instanceof Column column ) {
				size = column.getArrayLength();
				if ( size == null ) {
					throw new MappingException( "The sparse vector column [" + column.getName()
							+ "] has no length. Pinecone does not store the number of dimensions of a sparse vector,"
							+ " so specify it via @Array(length = ...)" );
				}
			}
			else {
				size = null;
			}
			return new PineconeSparseFloatVectorJdbcType(
					typeConfiguration.getJdbcTypeRegistry().getDescriptor( SqlTypes.FLOAT ),
					size
			);
		}

		@Override
		public int getDefaultSqlTypeCode() {
			return SqlTypes.SPARSE_VECTOR_FLOAT32;
		}
	}
}
