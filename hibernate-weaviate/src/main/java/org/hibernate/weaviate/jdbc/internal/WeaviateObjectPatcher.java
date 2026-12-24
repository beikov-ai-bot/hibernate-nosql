/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc.internal;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;

/**
 * Sends the partial update of an object that removes properties to the REST API of Weaviate.
 * <p>
 * Weaviate removes a property that a partial update sets to <code>null</code>, but the Java client
 * does not serialize <code>null</code>, and offers no means to send a request of one's own through its connection.
 * So this is the only request that the driver sends by itself.
 */
final class WeaviateObjectPatcher {

	// The timeouts that the Java client uses by default
	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds( 30 );
	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds( 120 );
	private static final Gson GSON = new GsonBuilder().serializeNulls().create();

	// Created on first use, since most applications never need it. An HTTP client is meant to be shared
	private static volatile HttpClient httpClient;

	private final String baseUrl;
	private final String apiKey;

	/**
	 * @param baseUrl The URL of the REST API e.g. <code>http://localhost:8080</code>
	 * @param apiKey The API key or <code>null</code>
	 */
	WeaviateObjectPatcher(String baseUrl, String apiKey) {
		this.baseUrl = baseUrl;
		this.apiKey = apiKey == null || apiKey.isEmpty() ? null : apiKey;
	}

	private static HttpClient httpClient() {
		HttpClient client = httpClient;
		if ( client == null ) {
			synchronized (WeaviateObjectPatcher.class) {
				client = httpClient;
				if ( client == null ) {
					httpClient = client = HttpClient.newBuilder().connectTimeout( CONNECT_TIMEOUT ).build();
				}
			}
		}
		return client;
	}

	/**
	 * Sets the given properties and vectors of the object and removes the given properties.
	 *
	 * @return Whether the object exists
	 */
	boolean patch(
			String collectionName,
			String id,
			Map<String, Object> properties,
			Collection<String> removedProperties,
			Map<String, float[]> vectors) throws SQLException {
		final JsonObject propertiesJson = GSON.toJsonTree( properties ).getAsJsonObject();
		for ( String removedProperty : removedProperties ) {
			propertiesJson.add( removedProperty, JsonNull.INSTANCE );
		}
		final JsonObject body = new JsonObject();
		body.addProperty( "class", collectionName );
		body.addProperty( "id", id );
		body.add( "properties", propertiesJson );
		if ( !vectors.isEmpty() ) {
			final JsonObject vectorsJson = new JsonObject();
			vectors.forEach( (name, vector) -> {
				final JsonArray array = new JsonArray( vector.length );
				for ( float element : vector ) {
					array.add( element );
				}
				vectorsJson.add( name, array );
			} );
			body.add( "vectors", vectorsJson );
		}
		final String path = "/v1/objects/" + collectionName + "/" + id;
		final HttpRequest.Builder request = HttpRequest.newBuilder( URI.create( baseUrl + path ) )
				.timeout( REQUEST_TIMEOUT )
				.header( "Content-Type", "application/json" )
				.method( "PATCH", HttpRequest.BodyPublishers.ofString( GSON.toJson( body ), StandardCharsets.UTF_8 ) );
		if ( apiKey != null ) {
			request.header( "Authorization", "Bearer " + apiKey );
		}
		final HttpResponse<String> response;
		try {
			response = httpClient().send( request.build(), HttpResponse.BodyHandlers.ofString( StandardCharsets.UTF_8 ) );
		}
		catch (IOException e) {
			throw new SQLException( "Weaviate request failed: PATCH " + path + ": " + e.getMessage(), e );
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SQLException( "Weaviate request was interrupted: PATCH " + path, e );
		}
		final int status = response.statusCode();
		if ( status == 404 ) {
			return false;
		}
		else if ( status < 200 || status >= 300 ) {
			throw new SQLException( "Weaviate request failed: HTTP " + status + ": PATCH " + path + ": " + response.body() );
		}
		return true;
	}
}
