/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.Dialect;
import org.hibernate.tool.schema.extract.spi.ColumnTypeInformation;
import org.hibernate.type.BasicType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.BasicPluralJavaType;
import org.hibernate.type.descriptor.java.PrimitiveByteArrayJavaType;
import org.hibernate.type.descriptor.jdbc.AggregateJdbcType;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.BasicExtractor;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeConstructor;
import org.hibernate.type.spi.TypeConfiguration;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetTime;
import java.time.ZoneOffset;

public class PineconeArrayJdbcType extends ArrayJdbcType {

	private static final long DAY_IN_MILLIS = 24 * 60 * 60 * 1000;
	private static final int MAX_OFFSET_SECONDS = 18 * 60 * 60;

	public PineconeArrayJdbcType(JdbcType elementJdbcType) {
		super( elementJdbcType );
	}

	@Override
	protected <T,E> Object[] convertToArray(
			BasicBinder<T> binder,
			ValueBinder<E> elementBinder,
			BasicPluralJavaType<E> pluralJavaType,
			T value,
			WrapperOptions options)
			throws SQLException {
		final var javaType = binder.getJavaType();
		final var elementJavaType = pluralJavaType.getElementJavaType();
		final var elements = javaType.unwrap( value, Object[].class, options );
		// The bind value of an element can be of a different type than the element, so the array can't be reused
		final Object[] result = new Object[elements.length];
		for ( int i = 0; i < elements.length; i++ ) {
			if ( elements[i] != null ) {
				result[i] = elementBinder.getBindValue( elementJavaType.cast( elements[i] ), options );
			}
		}
		return result;
	}

	@Override
	protected <X> X getArray(BasicExtractor<X> extractor, Array array, WrapperOptions options) throws SQLException {
		final var javaType = extractor.getJavaType();
		return array != null
			&& getElementJdbcType() instanceof AggregateJdbcType aggregateJdbcType
			&& aggregateJdbcType.getEmbeddableMappingType() != null
				? super.getArray( extractor, array, options )
				: javaType.wrap( toJavaArray( array, getElementJdbcType() ), options );
	}

	private static Object toJavaArray(@Nullable Array array, JdbcType expectedElementType) throws SQLException {
		if ( array == null ) {
			return null;
		}
		final Object javaArray = array.getArray();
		// Pinecone only supports lists of strings, so the driver stores the elements of every array as strings,
		// which we need to decode here
		if ( array.getBaseType() == SqlTypes.VARCHAR ) {
			final int elementTypeCode = expectedElementType.getDefaultSqlTypeCode();
			if ( elementTypeCode == SqlTypes.BOOLEAN || elementTypeCode == SqlTypes.BIT ) {
				final Object[] objectArray = (Object[]) javaArray;
				for ( int i = 0; i < objectArray.length; i++ ) {
					objectArray[i] = Boolean.valueOf( (String) objectArray[i] );
				}
			}
			else if ( expectedElementType.isInteger() ) {
				final Object[] objectArray = (Object[]) javaArray;
				for ( int i = 0; i < objectArray.length; i++ ) {
					objectArray[i] = Long.valueOf( (String) objectArray[i] );
				}
			}
			else if ( expectedElementType.isDecimal() ) {
				final Object[] objectArray = (Object[]) javaArray;
				for ( int i = 0; i < objectArray.length; i++ ) {
					objectArray[i] = new BigDecimal( (String) objectArray[i] );
				}
			}
			else if ( expectedElementType.isNumber() ) {
				final Object[] objectArray = (Object[]) javaArray;
				for ( int i = 0; i < objectArray.length; i++ ) {
					objectArray[i] = Double.valueOf( (String) objectArray[i] );
				}
			}
			else if ( expectedElementType.isBinary() ) {
				final Object[] objectArray = (Object[]) javaArray;
				for ( int i = 0; i < objectArray.length; i++ ) {
					objectArray[i] = PrimitiveByteArrayJavaType.INSTANCE.fromString( (String) objectArray[i] );
				}
			}
			else if ( expectedElementType.isTemporal() ) {
				final Object[] objectArray = (Object[]) javaArray;
				for ( int i = 0; i < objectArray.length; i++ ) {
					if ( objectArray[i] != null ) {
						// The driver stores temporal values as milliseconds since the epoch
						final Instant instant = Instant.ofEpochMilli( Long.parseLong( (String) objectArray[i] ) );
						if ( expectedElementType.getDefaultSqlTypeCode() == SqlTypes.TIME_UTC ) {
							objectArray[i] = toOffsetTime( instant.toEpochMilli() );
						}
						else if ( expectedElementType.getDefaultSqlTypeCode() == SqlTypes.TIMESTAMP_UTC
								|| expectedElementType.getDefaultSqlTypeCode() == SqlTypes.TIMESTAMP_WITH_TIMEZONE ) {
							objectArray[i] = instant.atOffset( ZoneOffset.UTC );
						}
						else {
							objectArray[i] = Timestamp.from( instant );
						}
					}
				}
			}
		}
		return array;
	}

	private static OffsetTime toOffsetTime(long epochMillis) {
		final ZoneOffset offset;
		if ( epochMillis < 0 ) {
			offset = ZoneOffset.ofTotalSeconds( MAX_OFFSET_SECONDS );
		}
		else if ( epochMillis >= DAY_IN_MILLIS ) {
			offset = ZoneOffset.ofTotalSeconds( -MAX_OFFSET_SECONDS );
		}
		else {
			offset = ZoneOffset.UTC;
		}
		return Instant.ofEpochMilli( epochMillis )
				.atOffset( offset )
				.toOffsetTime();
	}

	public static class PineconeArrayJdbcTypeConstructor implements JdbcTypeConstructor {
		public static final PineconeArrayJdbcTypeConstructor INSTANCE = new PineconeArrayJdbcTypeConstructor();

		public JdbcType resolveType(
				TypeConfiguration typeConfiguration,
				Dialect dialect,
				BasicType<?> elementType,
				ColumnTypeInformation columnTypeInformation) {
			return resolveType( typeConfiguration, dialect, elementType.getJdbcType(), columnTypeInformation );
		}

		public JdbcType resolveType(
				TypeConfiguration typeConfiguration,
				Dialect dialect,
				JdbcType elementType,
				ColumnTypeInformation columnTypeInformation) {
			return new PineconeArrayJdbcType( elementType );
		}

		@Override
		public int getDefaultSqlTypeCode() {
			return Types.ARRAY;
		}
	}
}
