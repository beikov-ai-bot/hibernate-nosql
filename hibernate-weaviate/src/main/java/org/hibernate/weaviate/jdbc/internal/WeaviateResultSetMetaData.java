/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc.internal;

import jakarta.annotation.Nullable;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

/**
 * Since Weaviate is schemaless, the column types are derived from the values of the result.
 */
public class WeaviateResultSetMetaData implements ResultSetMetaData {

	private final @Nullable String collectionName;
	private final List<String> fields;
	private final List<Object[]> rows;

	public WeaviateResultSetMetaData() {
		this( null, List.of(), List.of() );
	}

	public WeaviateResultSetMetaData(@Nullable String collectionName, List<String> fields, List<Object[]> rows) {
		this.collectionName = collectionName;
		this.fields = fields;
		this.rows = rows;
	}

	private void checkIndex(int column) throws SQLException {
		if ( column <= 0 || column > fields.size() ) {
			throw new SQLException( "Column index out of bounds: " + column );
		}
	}

	private @Nullable Object sampleValue(int column) throws SQLException {
		checkIndex( column );
		for ( Object[] row : rows ) {
			if ( row[column - 1] != null ) {
				return row[column - 1];
			}
		}
		return null;
	}

	@Override
	public int getColumnCount() throws SQLException {
		return fields.size();
	}

	@Override
	public boolean isAutoIncrement(int column) throws SQLException {
		checkIndex( column );
		return false;
	}

	@Override
	public boolean isCaseSensitive(int column) throws SQLException {
		checkIndex( column );
		return true;
	}

	@Override
	public boolean isSearchable(int column) throws SQLException {
		checkIndex( column );
		return true;
	}

	@Override
	public boolean isCurrency(int column) throws SQLException {
		checkIndex( column );
		return false;
	}

	@Override
	public int isNullable(int column) throws SQLException {
		checkIndex( column );
		return ResultSetMetaData.columnNullableUnknown;
	}

	@Override
	public boolean isSigned(int column) throws SQLException {
		checkIndex( column );
		return true;
	}

	@Override
	public int getColumnDisplaySize(int column) throws SQLException {
		checkIndex( column );
		return Integer.MAX_VALUE;
	}

	@Override
	public String getColumnLabel(int column) throws SQLException {
		return getColumnName( column );
	}

	@Override
	public String getColumnName(int column) throws SQLException {
		checkIndex( column );
		return fields.get( column - 1 );
	}

	@Override
	public int getPrecision(int column) throws SQLException {
		final Object value = sampleValue( column );
		return value instanceof Long ? 19 : value instanceof Double ? 17 : value instanceof Boolean ? 1 : 0;
	}

	@Override
	public int getScale(int column) throws SQLException {
		checkIndex( column );
		return 0;
	}

	@Override
	public String getTableName(int column) throws SQLException {
		checkIndex( column );
		return collectionName == null ? "" : collectionName;
	}

	@Override
	public String getSchemaName(int column) throws SQLException {
		checkIndex( column );
		return "";
	}

	@Override
	public String getCatalogName(int column) throws SQLException {
		checkIndex( column );
		return "";
	}

	@Override
	public int getColumnType(int column) throws SQLException {
		final Object value = sampleValue( column );
		if ( value instanceof Long ) {
			return Types.BIGINT;
		}
		else if ( value instanceof Double ) {
			return Types.DOUBLE;
		}
		else if ( value instanceof Boolean ) {
			return Types.BOOLEAN;
		}
		else if ( value instanceof Object[] || value instanceof float[] ) {
			return Types.ARRAY;
		}
		else {
			return Types.VARCHAR;
		}
	}

	@Override
	public String getColumnTypeName(int column) throws SQLException {
		final Object value = sampleValue( column );
		if ( value instanceof Object[] array ) {
			return typeName( array.length == 0 ? null : array[0] ) + "[]";
		}
		else if ( value instanceof float[] ) {
			return "float[]";
		}
		return typeName( value );
	}

	private static String typeName(@Nullable Object value) {
		if ( value instanceof Long ) {
			return "bigint";
		}
		else if ( value instanceof Double ) {
			return "double";
		}
		else if ( value instanceof Boolean ) {
			return "boolean";
		}
		else {
			return "varchar";
		}
	}

	@Override
	public String getColumnClassName(int column) throws SQLException {
		final Object value = sampleValue( column );
		return value == null ? String.class.getName() : value.getClass().getName();
	}

	@Override
	public boolean isReadOnly(int column) throws SQLException {
		checkIndex( column );
		return false;
	}

	@Override
	public boolean isWritable(int column) throws SQLException {
		checkIndex( column );
		return false;
	}

	@Override
	public boolean isDefinitelyWritable(int column) throws SQLException {
		checkIndex( column );
		return false;
	}

	@Override
	public <T> T unwrap(Class<T> iface) throws SQLException {
		return iface.cast( this );
	}

	@Override
	public boolean isWrapperFor(Class<?> iface) throws SQLException {
		return iface.isInstance( this );
	}
}
