/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc.internal;

import java.util.Locale;
import org.hibernate.type.SqlTypes;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Map;

public final class WeaviateArray implements Array {

	private final String baseTypeName;
	private final Object array;

	public WeaviateArray(String baseTypeName, Object array) {
		this.baseTypeName = baseTypeName;
		this.array = array;
	}

	@Override
	public String getBaseTypeName() throws SQLException {
		return baseTypeName;
	}

	@Override
	public int getBaseType() throws SQLException {
		final String typeName = baseTypeName == null ? "" : baseTypeName.toLowerCase( Locale.ROOT );
		return switch ( typeName ) {
			case "bigint" -> SqlTypes.BIGINT;
			case "integer" -> SqlTypes.INTEGER;
			case "smallint" -> SqlTypes.SMALLINT;
			case "tinyint" -> SqlTypes.TINYINT;
			case "boolean" -> SqlTypes.BOOLEAN;
			case "double", "double precision" -> SqlTypes.DOUBLE;
			case "float" -> SqlTypes.FLOAT;
			case "varchar", "text" -> SqlTypes.VARCHAR;
			default -> SqlTypes.OTHER;
		};
	}

	@Override
	public Object getArray() throws SQLException {
		return array;
	}

	@Override
	public Object getArray(Map<String, Class<?>> map) throws SQLException {
		return array;
	}

	@Override
	public Object getArray(long index, int count) throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public Object getArray(long index, int count, Map<String, Class<?>> map) throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public ResultSet getResultSet() throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public ResultSet getResultSet(Map<String, Class<?>> map) throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public ResultSet getResultSet(long index, int count) throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public ResultSet getResultSet(long index, int count, Map<String, Class<?>> map) throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public void free() throws SQLException {
	}
}
