/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc.internal;

import io.grpc.ManagedChannelBuilder;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;

import java.net.URI;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Properties;
import java.util.logging.Logger;

public class QdrantDriver implements Driver {

	/**
	 * The default gRPC port of Qdrant.
	 */
	public static final int DEFAULT_PORT = 6334;

	private static Driver registeredDriver;

	static {
		try {
			// moved the registerDriver from the constructor to here
			// because some clients call the driver themselves (I know, as
			// my early jdbc work did - and that was based on other examples).
			// Placing it here, means that the driver is registered once only.
			register();
		}
		catch (SQLException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	@Override
	public Connection connect(String url, Properties info) throws SQLException {
		if ( !acceptsURL( url ) ) {
			// As per the JDBC contract, return null for URLs of other drivers
			return null;
		}
		final URI uri;
		try {
			uri = URI.create( url.substring( "jdbc:".length() ) );
		}
		catch (IllegalArgumentException e) {
			throw new SQLException( "Malformed URL: " + url, e );
		}
		final String userName = info.getProperty( "user" );
		// The API key is only accepted as password, since a URL ends up in logs and error messages
		final String apiKey = info.getProperty( "password" );
		boolean secure = Boolean.parseBoolean( info.getProperty( "secure" ) );
		// Enabled by default
		boolean emptyArrayAsObject = !"false".equalsIgnoreCase( info.getProperty( "emptyArrayAsObject" ) );
		final String query = uri.getQuery();
		if ( query != null && !query.isEmpty() ) {
			for ( String queryPart : query.split( "&" ) ) {
				final String[] keyValue = queryPart.split( "=", 2 );
				if ( keyValue.length != 2 ) {
					throw new SQLException( "Malformed query parameter [" + keyValue[0] + "] in the URL" );
				}
				if ( keyValue[0].equals( "secure" ) ) {
					secure = Boolean.parseBoolean( keyValue[1] );
				}
				else if ( keyValue[0].equals( "apiKey" ) ) {
					throw new SQLException(
							"The API key can't be passed as URL parameter, pass it as JDBC password instead" );
				}
				else if ( keyValue[0].equals( "emptyArrayAsObject" ) ) {
					emptyArrayAsObject = Boolean.parseBoolean( keyValue[1] );
				}
			}
		}
		if ( uri.getHost() == null ) {
			throw new SQLException( "Malformed URL, expected jdbc:qdrant://<host>[:<port>] but got: " + url );
		}
		final int port = uri.getPort() == -1 ? DEFAULT_PORT : uri.getPort();
		final ManagedChannelBuilder<?> channelBuilder = ManagedChannelBuilder.forAddress( uri.getHost(), port )
				// The result of a query is a single message, which can exceed the default limit of 4 MiB
				.maxInboundMessageSize( Integer.MAX_VALUE );
		if ( secure ) {
			channelBuilder.useTransportSecurity();
		}
		else {
			channelBuilder.usePlaintext();
		}
		final QdrantGrpcClient.Builder clientBuilder = QdrantGrpcClient.newBuilder( channelBuilder.build(), true );
		if ( apiKey != null && !apiKey.isEmpty() ) {
			clientBuilder.withApiKey( apiKey );
		}
		return new QdrantConnection(
				new QdrantClient( clientBuilder.build() ),
				url,
				userName,
				emptyArrayAsObject
		);
	}

	@Override
	public boolean acceptsURL(String url) throws SQLException {
		return url != null && url.startsWith( "jdbc:qdrant:" );
	}

	@Override
	public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) throws SQLException {
		return new DriverPropertyInfo[0];
	}

	@Override
	public int getMajorVersion() {
		return 0;
	}

	@Override
	public int getMinorVersion() {
		return 0;
	}

	@Override
	public boolean jdbcCompliant() {
		return false;
	}

	@Override
	public Logger getParentLogger() throws SQLFeatureNotSupportedException {
		return null;
	}

	public static void register() throws SQLException {
		if ( isRegistered() ) {
			throw new IllegalStateException(
					"Driver is already registered. It can only be registered once." );
		}
		QdrantDriver registeredDriver = new QdrantDriver();
		DriverManager.registerDriver( registeredDriver );
		QdrantDriver.registeredDriver = registeredDriver;
	}

	/**
	 * According to JDBC specification, this driver is registered against {@link DriverManager} when
	 * the class is loaded. To avoid leaks, this method allow unregistering the driver so that the
	 * class can be gc'ed if necessary.
	 *
	 * @throws IllegalStateException if the driver is not registered
	 * @throws SQLException if deregistering the driver fails
	 */
	public static void deregister() throws SQLException {
		if ( registeredDriver == null ) {
			throw new IllegalStateException(
					"Driver is not registered (or it has not been registered using QdrantDriver.register() method)" );
		}
		DriverManager.deregisterDriver( registeredDriver );
		registeredDriver = null;
	}

	/**
	 * @return {@code true} if the driver is registered against {@link DriverManager}
	 */
	public static boolean isRegistered() {
		return registeredDriver != null;
	}
}
