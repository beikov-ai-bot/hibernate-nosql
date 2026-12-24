/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc.internal;

import io.weaviate.client6.v1.api.Authentication;
import io.weaviate.client6.v1.api.WeaviateClient;

import java.net.URI;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Properties;
import java.util.logging.Logger;

public class WeaviateDriver implements Driver {

	/**
	 * The default port of the REST API of Weaviate.
	 */
	public static final int DEFAULT_PORT = 8080;
	/**
	 * The default port of the gRPC API of Weaviate.
	 */
	public static final int DEFAULT_GRPC_PORT = 50051;
	/**
	 * The default port of both APIs, if TLS is used.
	 */
	public static final int DEFAULT_SECURE_PORT = 443;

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
		String grpcHost = info.getProperty( "grpcHost" );
		String grpcPort = info.getProperty( "grpcPort" );
		// Disabled by default
		boolean forceInsertBatch = Boolean.parseBoolean( info.getProperty( "forceInsertBatch" ) );
		final String query = uri.getQuery();
		if ( query != null && !query.isEmpty() ) {
			for ( String queryPart : query.split( "&" ) ) {
				final String[] keyValue = queryPart.split( "=", 2 );
				if ( keyValue.length != 2 ) {
					throw new SQLException( "Malformed query parameter [" + keyValue[0] + "] in the URL" );
				}
				switch ( keyValue[0] ) {
					case "secure" -> secure = Boolean.parseBoolean( keyValue[1] );
					case "apiKey" -> throw new SQLException(
							"The API key can't be passed as URL parameter, pass it as JDBC password instead" );
					case "grpcHost" -> grpcHost = keyValue[1];
					case "grpcPort" -> grpcPort = keyValue[1];
					case "forceInsertBatch" -> forceInsertBatch = Boolean.parseBoolean( keyValue[1] );
				}
			}
		}
		final String host = uri.getHost();
		if ( host == null ) {
			throw new SQLException( "Malformed URL, expected jdbc:weaviate://<host>[:<port>] but got: " + url );
		}
		final int port = uri.getPort() != -1 ? uri.getPort() : secure ? DEFAULT_SECURE_PORT : DEFAULT_PORT;
		final int effectiveGrpcPort;
		try {
			effectiveGrpcPort = grpcPort != null && !grpcPort.isEmpty()
					? Integer.parseInt( grpcPort )
					: secure ? DEFAULT_SECURE_PORT : DEFAULT_GRPC_PORT;
		}
		catch (NumberFormatException e) {
			throw new SQLException( "Malformed gRPC port: " + grpcPort, e );
		}
		final String scheme = secure ? "https" : "http";
		final String effectiveGrpcHost = grpcHost == null || grpcHost.isEmpty() ? host : grpcHost;
		final WeaviateClient client;
		try {
			client = WeaviateClient.connectToCustom( config -> {
				config.scheme( scheme )
						.httpHost( host )
						.httpPort( port )
						.grpcHost( effectiveGrpcHost )
						.grpcPort( effectiveGrpcPort );
				if ( apiKey != null && !apiKey.isEmpty() ) {
					config.authentication( Authentication.apiKey( apiKey ) );
				}
				return config;
			} );
		}
		catch (RuntimeException e) {
			throw new SQLException( "Failed to connect to Weaviate at " + url + ": " + e.getMessage(), e );
		}
		return new WeaviateConnection(
				client,
				new WeaviateObjectPatcher( scheme + "://" + ( host.contains( ":" ) ? "[" + host + "]" : host ) + ":" + port, apiKey ),
				url,
				userName,
				forceInsertBatch
		);
	}

	@Override
	public boolean acceptsURL(String url) throws SQLException {
		return url != null && url.startsWith( "jdbc:weaviate:" );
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
		WeaviateDriver registeredDriver = new WeaviateDriver();
		DriverManager.registerDriver( registeredDriver );
		WeaviateDriver.registeredDriver = registeredDriver;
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
					"Driver is not registered (or it has not been registered using WeaviateDriver.register() method)" );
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
