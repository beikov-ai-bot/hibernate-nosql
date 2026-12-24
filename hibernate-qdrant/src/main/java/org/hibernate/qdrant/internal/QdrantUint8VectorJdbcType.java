/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.internal;

import org.hibernate.qdrant.QdrantTypes;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.BasicExtractor;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.spi.TypeConfiguration;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * The type for {@link QdrantTypes#VECTOR_UINT8}, which maps a <code>byte[]</code> of unsigned values.
 * <p>
 * Qdrant transfers the dimensions of every dense vector as floats, so the bytes are converted to the floats
 * of their unsigned values and back. The driver is not aware of the type of a vector.
 */
public class QdrantUint8VectorJdbcType extends ArrayJdbcType {

	public QdrantUint8VectorJdbcType(JdbcType elementJdbcType) {
		super( elementJdbcType );
	}

	@Override
	public int getDefaultSqlTypeCode() {
		return QdrantTypes.VECTOR_UINT8;
	}

	@Override
	public JavaType<?> getRecommendedJavaType(Integer precision, Integer scale, TypeConfiguration typeConfiguration) {
		return typeConfiguration.getJavaTypeRegistry().resolveDescriptor( byte[].class );
	}

	static float[] toFloats(byte[] bytes) {
		if ( bytes == null ) {
			return null;
		}
		final float[] floats = new float[bytes.length];
		for ( int i = 0; i < bytes.length; i++ ) {
			floats[i] = Byte.toUnsignedInt( bytes[i] );
		}
		return floats;
	}

	static byte[] toBytes(float[] floats) {
		if ( floats == null ) {
			return null;
		}
		final byte[] bytes = new byte[floats.length];
		for ( int i = 0; i < floats.length; i++ ) {
			bytes[i] = (byte) (int) floats[i];
		}
		return bytes;
	}

	@Override
	public <X> ValueExtractor<X> getExtractor(JavaType<X> javaTypeDescriptor) {
		return new BasicExtractor<>( javaTypeDescriptor, this ) {
			@Override
			protected X doExtract(ResultSet rs, int paramIndex, WrapperOptions options) throws SQLException {
				return javaTypeDescriptor.wrap( toBytes( rs.getObject( paramIndex, float[].class ) ), options );
			}

			@Override
			protected X doExtract(CallableStatement statement, int index, WrapperOptions options) throws SQLException {
				return javaTypeDescriptor.wrap( toBytes( statement.getObject( index, float[].class ) ), options );
			}

			@Override
			protected X doExtract(CallableStatement statement, String name, WrapperOptions options) throws SQLException {
				return javaTypeDescriptor.wrap( toBytes( statement.getObject( name, float[].class ) ), options );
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
				return toFloats( javaTypeDescriptor.unwrap( value, byte[].class, options ) );
			}
		};
	}
}
