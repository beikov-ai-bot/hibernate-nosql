/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.List;

public class PineconeResultSet extends AbstractResultSet<PineconeStatement> {

	private final String indexName;
	private final List<String> fields;
	private final List<Object[]> rows;
	private PineconeResultSetMetaData resultSetMetaData;

	public PineconeResultSet(PineconeStatement statement, String indexName, PineconeConnection.QueryResult result) {
		super( statement );
		this.indexName = indexName;
		this.fields = result.fields();
		this.rows = result.rows();
	}

	@Override
	protected int resultSize() {
		return rows.size();
	}

	@Override
	public void close() throws SQLException {
		resultSetMetaData = null;
		super.close();
	}

	@Override
	public ResultSetMetaData getMetaData() throws SQLException {
		checkClosed();
		if ( resultSetMetaData == null ) {
			resultSetMetaData = new PineconeResultSetMetaData( indexName, fields, rows );
		}
		return resultSetMetaData;
	}

	@Override
	public int findColumn(String columnLabel) throws SQLException {
		return getColumnIndex( columnLabel ) + 1;
	}

	@Override
	protected int getColumnIndex(String columnLabel) throws SQLException {
		checkClosed();
		final int index = fields.indexOf( columnLabel );
		if ( index == -1 ) {
			throw new SQLException( "Column not found: " + columnLabel );
		}
		return index;
	}

	@Override
	protected Object getValue(int columnIndex) throws SQLException {
		checkIndex( columnIndex, fields.size() );
		final Object value = rows.get( position )[columnIndex - 1];
		wasNull = value == null;
		return value;
	}

	@Override
	protected Object getValue(String columnLabel) throws SQLException {
		return getValue( getColumnIndex( columnLabel ) + 1 );
	}
}
