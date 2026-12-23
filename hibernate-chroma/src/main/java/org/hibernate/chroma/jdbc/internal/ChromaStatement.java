/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc.internal;

import com.google.gson.JsonParseException;
import org.hibernate.chroma.jdbc.ChromaJsonHelper;
import org.hibernate.chroma.jdbc.AbstractChromaAdd;
import org.hibernate.chroma.jdbc.AbstractChromaQuery;
import org.hibernate.chroma.jdbc.ChromaCreateCollection;
import org.hibernate.chroma.jdbc.ChromaDelete;
import org.hibernate.chroma.jdbc.ChromaDropCollection;
import org.hibernate.chroma.jdbc.ChromaGet;
import org.hibernate.chroma.jdbc.ChromaQuery;
import org.hibernate.chroma.jdbc.ChromaTruncateCollection;
import org.hibernate.chroma.jdbc.ChromaUpdate;
import org.hibernate.chroma.jdbc.ChromaStatementDefinition;

import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ChromaStatement implements Statement {

	private static final Object[] NO_ARGS = new Object[0];

	final ChromaConnection connection;

	ArrayList<String> batchStatements;
	boolean closed;
	ResultSet resultSet;
	ResultSet generatedResultSet;
	int updateCount = -1;

	public ChromaStatement(ChromaConnection connection) {
		this.connection = connection;
	}

	ChromaStatementDefinition statementDefinition(String sql) throws SQLException {
		checkClosed();
		resultSet = null;
		generatedResultSet = null;
		updateCount = -1;
		try {
			return ChromaJsonHelper.parseDefinition( sql );
		}
		catch (JsonParseException e) {
			throw new SQLException( "Invalid statement", e );
		}
	}

	void checkClosed() throws SQLException {
		if ( closed ) {
			throw new SQLException( "Statement has been closed" );
		}
	}

	@Override
	public ResultSet executeQuery(String sql) throws SQLException {
		ChromaStatementDefinition statement = statementDefinition( sql );
		return executeQuery( statement, NO_ARGS );
	}

	protected ResultSet executeQuery(ChromaStatementDefinition statement, Object[] params) throws SQLException {
		if ( statement instanceof ChromaGet get ) {
			return resultSet = new ChromaResultSet( this, get.getCollection(), connection.executeGet( get, params ) );
		}
		else if ( statement instanceof ChromaQuery query ) {
			return resultSet = new ChromaResultSet( this, query.getCollection(), connection.executeQuery( query, params ) );
		}
		else {
			throw new SQLException(
					"Invalid statement type, expected query but got: " + statement.getClass().getSimpleName() );
		}
	}

	@Override
	public int executeUpdate(String sql) throws SQLException {
		ChromaStatementDefinition statement = statementDefinition( sql );
		return executeUpdate( statement, NO_ARGS );
	}

	int executeUpdate(ChromaStatementDefinition statement, Object[] parameterValues) throws SQLException {
		if ( statement instanceof ChromaCreateCollection createCollection ) {
			connection.createCollection( createCollection );
			updateCount = 0;
		}
		else if ( statement instanceof ChromaDropCollection dropCollection ) {
			connection.dropCollection( dropCollection );
			updateCount = 0;
		}
		else if ( statement instanceof ChromaTruncateCollection truncateCollection ) {
			updateCount = connection.truncateCollection( truncateCollection );
		}
		else if ( statement instanceof AbstractChromaAdd add ) {
			updateCount = connection.executeAdd( add, List.<Object[]>of( parameterValues ) );
		}
		else if ( statement instanceof ChromaUpdate update ) {
			updateCount = connection.executeUpdate( update, parameterValues );
		}
		else if ( statement instanceof ChromaDelete delete ) {
			updateCount = connection.executeDelete( delete, parameterValues );
		}
		else {
			throw new SQLException(
					"Unsupported statement type for executeUpdate: " + statement.getClass().getSimpleName() );
		}
		return updateCount;
	}

	int[] executeBatchUpdate(ChromaStatementDefinition statement, ArrayList<Object[]> batchParameterValues) throws SQLException {
		int[] result = new int[batchParameterValues.size()];
		int i = 0;

		if ( statement instanceof AbstractChromaAdd add ) {
			updateCount = connection.executeAdd( add, batchParameterValues );
			Arrays.fill( result, add.getRecords().size() );
		}
		else {
			for ( Object[] batchParams : batchParameterValues ) {
				try {
					result[i] = executeUpdate( statement, batchParams );
				}
				catch (SQLException ex) {
					int[] partial = new int[i];
					System.arraycopy( result, 0, partial, 0, i );
					throw new BatchUpdateException( ex.getMessage(), ex.getSQLState(), partial, ex );
				}

				++i;
			}
		}
		return result;
	}

	boolean execute(ChromaStatementDefinition statement, Object[] parameterValues) throws SQLException {
		if ( statement instanceof AbstractChromaQuery ) {
			executeQuery( statement, parameterValues );
			return true;
		}
		else {
			executeUpdate( statement, parameterValues );
			return false;
		}
	}

	@Override
	public ResultSet getGeneratedKeys() throws SQLException {
		checkClosed();
		if ( generatedResultSet == null ) {
			generatedResultSet = new ChromaEmptyResultSet( this );
		}
		return generatedResultSet;
	}

	@Override
	public boolean execute(String sql) throws SQLException {
		ChromaStatementDefinition statement = statementDefinition(sql);
		return execute( statement, NO_ARGS );
	}

	@Override
	public ResultSet getResultSet() throws SQLException {
		checkClosed();
		return resultSet;
	}

	@Override
	public int getUpdateCount() throws SQLException {
		checkClosed();
		return updateCount;
	}

	@Override
	public int executeUpdate(String sql, int autoGeneratedKeys) throws SQLException {
		return executeUpdate( sql );
	}

	@Override
	public int executeUpdate(String sql, int[] columnIndexes) throws SQLException {
		return executeUpdate( sql );
	}

	@Override
	public int executeUpdate(String sql, String[] columnNames) throws SQLException {
		return executeUpdate( sql );
	}

	@Override
	public boolean execute(String sql, int autoGeneratedKeys) throws SQLException {
		return execute( sql );
	}

	@Override
	public boolean execute(String sql, int[] columnIndexes) throws SQLException {
		return execute( sql );
	}

	@Override
	public boolean execute(String sql, String[] columnNames) throws SQLException {
		return execute( sql );
	}

	@Override
	public void close() throws SQLException {
		closed = true;
	}

	@Override
	public int getMaxFieldSize() throws SQLException {
		checkClosed();
		return 0;
	}

	@Override
	public void setMaxFieldSize(int max) throws SQLException {
		checkClosed();
	}

	@Override
	public int getMaxRows() throws SQLException {
		checkClosed();
		return 0;
	}

	@Override
	public void setMaxRows(int max) throws SQLException {
		checkClosed();
	}

	@Override
	public void setEscapeProcessing(boolean enable) throws SQLException {
		checkClosed();
	}

	@Override
	public int getQueryTimeout() throws SQLException {
		checkClosed();
		return 0;
	}

	@Override
	public void setQueryTimeout(int seconds) throws SQLException {
		checkClosed();
	}

	@Override
	public void cancel() throws SQLException {
		checkClosed();
	}

	@Override
	public SQLWarning getWarnings() throws SQLException {
		checkClosed();
		return null;
	}

	@Override
	public void clearWarnings() throws SQLException {
		checkClosed();
	}

	@Override
	public void setCursorName(String name) throws SQLException {
		checkClosed();
	}

	@Override
	public boolean getMoreResults() throws SQLException {
		checkClosed();
		return false;
	}

	@Override
	public void setFetchDirection(int direction) throws SQLException {
		checkClosed();
	}

	@Override
	public int getFetchDirection() throws SQLException {
		checkClosed();
		return 0;
	}

	@Override
	public void setFetchSize(int rows) throws SQLException {
		checkClosed();
	}

	@Override
	public int getFetchSize() throws SQLException {
		checkClosed();
		return 0;
	}

	@Override
	public int getResultSetConcurrency() throws SQLException {
		return ResultSet.CONCUR_READ_ONLY;
	}

	@Override
	public int getResultSetType() throws SQLException {
		return ResultSet.TYPE_FORWARD_ONLY;
	}

	@Override
	public void addBatch(String sql) throws SQLException {
		checkClosed();
		if ( sql != null && !sql.isBlank() ) {
			if ( batchStatements == null ) {
				batchStatements = new ArrayList<>();
			}
			batchStatements.add( sql );
		}
		else {
			throw new SQLException( "Illegal null or empty sql" );
		}
	}

	@Override
	public void clearBatch() throws SQLException {
		checkClosed();
		if ( batchStatements != null ) {
			batchStatements.clear();
		}
	}

	@Override
	public int[] executeBatch() throws SQLException {
		checkClosed();
		int[] result = new int[batchStatements.size()];
		int i = 0;

		for ( String sql : batchStatements ) {
			try {
				result[i] = executeUpdate( sql );
			}
			catch (SQLException ex) {
				int[] partial = new int[i];
				System.arraycopy( result, 0, partial, 0, i );
				throw new BatchUpdateException( ex.getMessage(), ex.getSQLState(), partial, ex );
			}

			++i;
		}

		this.clearBatch();
		return result;
	}

	@Override
	public Connection getConnection() throws SQLException {
		return connection;
	}

	@Override
	public boolean getMoreResults(int current) throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public int getResultSetHoldability() throws SQLException {
		return ResultSet.HOLD_CURSORS_OVER_COMMIT;
	}

	@Override
	public boolean isClosed() throws SQLException {
		return closed;
	}

	@Override
	public void setPoolable(boolean poolable) throws SQLException {
		checkClosed();
	}

	@Override
	public boolean isPoolable() throws SQLException {
		checkClosed();
		return false;
	}

	@Override
	public void closeOnCompletion() throws SQLException {
		checkClosed();
	}

	@Override
	public boolean isCloseOnCompletion() throws SQLException {
		checkClosed();
		return false;
	}

	@Override
	public <T> T unwrap(Class<T> iface) throws SQLException {
		return iface.cast(this);
	}

	@Override
	public boolean isWrapperFor(Class<?> iface) throws SQLException {
		return iface.isInstance(this);
	}
}
