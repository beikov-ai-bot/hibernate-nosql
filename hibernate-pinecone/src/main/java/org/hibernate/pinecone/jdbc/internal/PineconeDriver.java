/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import java.net.URI;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.time.Duration;
import java.util.Locale;
import java.util.Properties;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public class PineconeDriver implements Driver {

	// The first API version that has the Documents API
	private static final String DOCUMENTS_API_VERSION = "2026-07";
	private static final Pattern API_VERSION_PATTERN = Pattern.compile( "\\d{4}-\\d{2}" );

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
		final String apiKey = info.getProperty( "password" );
		// The parameters can be given as properties or as query parameters of the URL, which take precedence
		final Properties parameters = new Properties();
		parameters.putAll( info );
		final String query = uri.getQuery();
		if ( query != null && !query.isEmpty() ) {
			for ( String queryPart : query.split( "&" ) ) {
				final String[] keyValue = queryPart.split( "=" );
				if ( keyValue.length != 2 ) {
					throw new SQLException( "Malformed query: " + uri );
				}
				parameters.setProperty( keyValue[0], keyValue[1] );
			}
		}
		if ( uri.getHost() == null ) {
			throw new SQLException( "Malformed URL, expected jdbc:pinecone://<host>[:<port>] but got: " + url );
		}
		final String api = parameters.getProperty( "api", "documents" ).toLowerCase( Locale.ROOT );
		if ( !api.equals( "documents" ) && !api.equals( "vectors" ) ) {
			throw new SQLException( "Unsupported value [" + api + "] for the URL parameter api, expected documents or vectors" );
		}
		final boolean documentsApi = api.equals( "documents" );
		// The Vectors API defaults to the last API version before the Documents API was introduced
		final String apiVersion = parameters.getProperty(
				"apiVersion",
				documentsApi ? PineconeConnection.LATEST_API_VERSION : PineconeConnection.LEGACY_API_VERSION
		);
		if ( !API_VERSION_PATTERN.matcher( apiVersion ).matches()
				|| apiVersion.compareTo( PineconeConnection.LATEST_API_VERSION ) > 0 ) {
			throw new SQLException( "Unsupported value [" + apiVersion + "] for the URL parameter apiVersion, expected a version "
					+ "of the form YYYY-MM up to " + PineconeConnection.LATEST_API_VERSION );
		}
		if ( documentsApi && apiVersion.compareTo( DOCUMENTS_API_VERSION ) < 0 ) {
			throw new SQLException( "The Documents API requires the API version " + DOCUMENTS_API_VERSION
					+ " or newer, but the URL parameter apiVersion is: " + apiVersion );
		}
		// Only the Documents API reports how many documents a delete by filter matched
		final String deleteByFilter = parameters.getProperty( "deleteByFilter", documentsApi ? "native" : "emulated" )
				.toLowerCase( Locale.ROOT );
		if ( !deleteByFilter.equals( "native" ) && !deleteByFilter.equals( "emulated" ) ) {
			throw new SQLException( "Unsupported value [" + deleteByFilter
					+ "] for the URL parameter deleteByFilter, expected native or emulated" );
		}
		final boolean secure = !"false".equalsIgnoreCase( parameters.getProperty( "secure" ) );
		// The index information is cached unless that is disabled explicitly
		final boolean indexCache = !"false".equalsIgnoreCase( parameters.getProperty( "indexCache" ) );
		final String controlUrl = ( secure ? "https" : "http" ) + "://" + uri.getHost()
				+ ( uri.getPort() == -1 ? "" : ":" + uri.getPort() );
		final HttpClient.Builder clientBuilder = HttpClient.newBuilder();
		if ( !secure ) {
			// Without TLS, HTTP/2 requires an upgrade request, which a local server like Pinecone Local need not support
			clientBuilder.version( HttpClient.Version.HTTP_1_1 );
		}
		final HttpClient client = clientBuilder
				.connectTimeout( Duration.ofSeconds( 30 ) )
				.build();
		return new PineconeConnection(
				client,
				url,
				controlUrl,
				secure,
				apiKey,
				documentsApi,
				apiVersion,
				// The default namespace
				parameters.getProperty( "namespace", "" ),
				parameters.getProperty( "cloud", "aws" ),
				parameters.getProperty( "region", "us-east-1" ),
				indexCache,
				deleteByFilter.equals( "native" )
		);
	}

	@Override
	public boolean acceptsURL(String url) throws SQLException {
		return url != null && url.startsWith( "jdbc:pinecone:" );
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
		PineconeDriver registeredDriver = new PineconeDriver();
		DriverManager.registerDriver( registeredDriver );
		PineconeDriver.registeredDriver = registeredDriver;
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
					"Driver is not registered (or it has not been registered using PineconeDriver.register() method)" );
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
