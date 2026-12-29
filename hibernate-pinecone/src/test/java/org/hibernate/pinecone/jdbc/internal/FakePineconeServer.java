/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * An in-memory stand-in for the control plane and the Documents API of Pinecone, as of the API version 2026-10.
 * <p>
 * There is no emulator for the Documents API, so this implements the requests the driver sends as the
 * OpenAPI specification of Pinecone describes them, and rejects what the specification rejects.
 * It tells whether the driver sends well-formed requests and handles the responses, but it can't tell
 * how Pinecone behaves where the specification is silent. In particular, the following is assumed:
 * <ul>
 *     <li>A filter can only refer to metadata, not to the fields of the schema, except for the text-match operators
 *     on a text field, which split a text into lowercase words without stemming them</li>
 *     <li><code>$ne</code> and <code>$nin</code> also match documents that lack the key, like for the Vectors API</li>
 *     <li>The score is the cosine similarity, the dot product or the squared euclidean distance,
 *     and the dot product for a sparse vector</li>
 *     <li>An update of a document that does not exist is ignored</li>
 * </ul>
 */
public final class FakePineconeServer implements AutoCloseable {

	/**
	 * A request that the server received.
	 */
	public record Request(String method, String path, String apiVersion, JsonObject body) {
	}

	private static final class StatusException extends RuntimeException {
		final int status;

		StatusException(int status, String message) {
			super( message );
			this.status = status;
		}
	}

	private static final class Index {
		final JsonObject fields;
		// The documents by namespace and id
		final Map<String, Map<String, JsonObject>> namespaces = new ConcurrentHashMap<>();

		Index(JsonObject fields) {
			this.fields = fields;
		}

		String type(String field) {
			return fields.get( field ) instanceof JsonObject definition ? definition.get( "type" ).getAsString() : null;
		}
	}

	private static final Set<String> FIELD_TYPES = Set.of( "dense_vector", "sparse_vector", "string" );

	private final HttpServer server;
	private final Map<String, Index> indexes = new ConcurrentHashMap<>();
	private final List<Request> requests = new CopyOnWriteArrayList<>();
	private volatile boolean recordRequests = true;

	public FakePineconeServer() throws IOException {
		this( 0 );
	}

	/**
	 * @param port The port to listen on, or 0 for any free port
	 */
	public FakePineconeServer(int port) throws IOException {
		server = HttpServer.create( new InetSocketAddress( "127.0.0.1", port ), 0 );
		server.createContext( "/", this::handle );
		server.start();
	}

	/**
	 * Runs the server on the given port until the process is stopped, to run other test suites against it.
	 */
	public static void main(String[] args) throws IOException {
		final FakePineconeServer fakeServer = new FakePineconeServer( args.length == 0 ? 5079 : Integer.parseInt( args[0] ) );
		fakeServer.recordRequests = false;
		System.out.println( "Listening on " + fakeServer.host() );
	}

	public String host() {
		return "127.0.0.1:" + server.getAddress().getPort();
	}

	public List<Request> requests() {
		return requests;
	}

	/**
	 * The last request whose path ends with the given suffix.
	 */
	public Request lastRequest(String pathSuffix) {
		for ( int i = requests.size() - 1; i >= 0; i-- ) {
			if ( requests.get( i ).path().endsWith( pathSuffix ) ) {
				return requests.get( i );
			}
		}
		throw new AssertionError( "No request to " + pathSuffix + " in " + requests );
	}

	/**
	 * The stored document, or {@code null} if there is none.
	 */
	public JsonObject document(String indexName, String id) {
		final Index index = indexes.get( indexName );
		final Map<String, JsonObject> documents = index == null ? null : index.namespaces.get( "__default__" );
		return documents == null ? null : documents.get( id );
	}

	@Override
	public void close() {
		server.stop( 0 );
	}

	private void handle(HttpExchange exchange) throws IOException {
		int status;
		String response;
		try {
			final String text = new String( exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8 );
			final JsonObject body = text.isEmpty() ? null : JsonParser.parseString( text ).getAsJsonObject();
			final String method = exchange.getRequestMethod();
			final String path = exchange.getRequestURI().getPath();
			final String apiVersion = exchange.getRequestHeaders().getFirst( "X-Pinecone-Api-Version" );
			if ( recordRequests ) {
				requests.add( new Request( method, path, apiVersion, body ) );
			}
			if ( apiVersion == null ) {
				throw new StatusException( 400, "Missing API version" );
			}
			final Object[] result = route( method, path, body );
			status = (int) result[0];
			response = result[1] == null ? "" : result[1].toString();
		}
		catch (StatusException e) {
			status = e.status;
			final JsonObject error = new JsonObject();
			error.addProperty( "code", "INVALID_ARGUMENT" );
			error.addProperty( "message", e.getMessage() );
			final JsonObject json = new JsonObject();
			json.add( "error", error );
			json.addProperty( "status", status );
			response = json.toString();
		}
		catch (RuntimeException e) {
			status = 500;
			response = "{\"error\":{\"code\":\"INTERNAL\",\"message\":\"" + e + "\"},\"status\":500}";
		}
		final byte[] bytes = response.getBytes( StandardCharsets.UTF_8 );
		exchange.getResponseHeaders().add( "Content-Type", "application/json" );
		exchange.sendResponseHeaders( status, bytes.length == 0 ? -1 : bytes.length );
		if ( bytes.length != 0 ) {
			exchange.getResponseBody().write( bytes );
		}
		exchange.close();
	}

	private Object[] route(String method, String path, JsonObject body) {
		final String[] segments = path.substring( 1 ).split( "/" );
		if ( segments[0].equals( "indexes" ) ) {
			if ( segments.length == 1 && method.equals( "POST" ) ) {
				return new Object[] { 201, createIndex( body ) };
			}
			else if ( segments.length == 1 && method.equals( "GET" ) ) {
				final JsonArray list = new JsonArray();
				for ( String name : new TreeMap<>( indexes ).keySet() ) {
					list.add( describe( name ) );
				}
				final JsonObject json = new JsonObject();
				json.add( "indexes", list );
				return new Object[] { 200, json };
			}
			else if ( segments.length == 2 && method.equals( "GET" ) ) {
				return new Object[] { 200, describe( segments[1] ) };
			}
			else if ( segments.length == 2 && method.equals( "DELETE" ) ) {
				if ( indexes.remove( segments[1] ) == null ) {
					throw new StatusException( 404, "Index " + segments[1] + " not found" );
				}
				return new Object[] { 202, null };
			}
		}
		// The host of an index is a path of this server
		else if ( segments[0].equals( "index" ) && segments.length >= 4 && segments[2].equals( "namespaces" ) ) {
			final Index index = indexes.get( segments[1] );
			if ( index == null ) {
				throw new StatusException( 404, "Index " + segments[1] + " not found" );
			}
			final String namespace = segments[3];
			if ( segments.length == 4 && method.equals( "GET" ) ) {
				final Map<String, JsonObject> documents = index.namespaces.get( namespace );
				if ( documents == null ) {
					throw new StatusException( 404, "Namespace not found" );
				}
				final JsonObject json = new JsonObject();
				json.addProperty( "name", namespace );
				json.addProperty( "record_count", Integer.toString( documents.size() ) );
				json.addProperty( "size_bytes", "0" );
				return new Object[] { 200, json };
			}
			else if ( segments.length == 6 && segments[4].equals( "documents" ) && method.equals( "POST" ) && body != null ) {
				return switch ( segments[5] ) {
					case "upsert" -> new Object[] { 202, upsert( index, namespace, body ) };
					case "fetch" -> new Object[] { 200, fetch( index, namespace, body ) };
					case "list" -> new Object[] { 200, list( index, namespace, body ) };
					case "search" -> new Object[] { 200, search( index, namespace, body ) };
					case "update" -> new Object[] { 202, update( index, namespace, body ) };
					case "delete" -> new Object[] { 202, delete( index, namespace, body ) };
					default -> throw new StatusException( 404, "Not found: " + path );
				};
			}
		}
		throw new StatusException( 404, "Not found: " + method + " " + path );
	}

	private static void requireOnly(JsonObject object, String... properties) {
		final Set<String> allowed = Set.of( properties );
		for ( String property : object.keySet() ) {
			if ( !allowed.contains( property ) ) {
				throw new StatusException( 400, "Unknown property: " + property );
			}
		}
	}

	// -------------- Control plane

	private JsonObject createIndex(JsonObject body) {
		requireOnly( body, "name", "deployment", "schema", "cmek_id", "read_capacity", "tags", "deletion_protection" );
		final String name = body.get( "name" ).getAsString();
		if ( !name.matches( "[a-z0-9]([a-z0-9-]{0,43}[a-z0-9])?" ) ) {
			throw new StatusException( 400, "Invalid index name: " + name );
		}
		if ( !( body.get( "schema" ) instanceof JsonObject schema ) || !( schema.get( "fields" ) instanceof JsonObject fields )
				|| fields.isEmpty() ) {
			throw new StatusException( 400, "The schema requires at least one field" );
		}
		requireOnly( schema, "fields" );
		if ( body.get( "deployment" ) instanceof JsonObject deployment ) {
			requireOnly( deployment, "deployment_type", "cloud", "region" );
			if ( !"managed".equals( deployment.get( "deployment_type" ).getAsString() )
					|| !deployment.has( "cloud" ) || !deployment.has( "region" ) ) {
				throw new StatusException( 400, "Invalid deployment" );
			}
		}
		int denseVectors = 0;
		int sparseVectors = 0;
		for ( Map.Entry<String, JsonElement> entry : fields.entrySet() ) {
			final String fieldName = entry.getKey();
			final JsonObject field = entry.getValue().getAsJsonObject();
			final String type = field.get( "type" ).getAsString();
			// The reserved name of the dense vector of an index for the Vectors API, which this server does not implement
			final boolean reserved = fieldName.startsWith( "_" ) && !fieldName.equals( "_values" );
			if ( fieldName.startsWith( "$" ) || reserved || fieldName.getBytes( StandardCharsets.UTF_8 ).length > 64 ) {
				throw new StatusException( 400, "Invalid field name: " + fieldName );
			}
			if ( !FIELD_TYPES.contains( type ) ) {
				throw new StatusException( 400, "Invalid field type: " + type );
			}
			if ( type.equals( "dense_vector" ) ) {
				requireOnly( field, "type", "description", "dimension", "metric" );
				final int dimension = field.get( "dimension" ).getAsInt();
				if ( dimension < 1 || dimension > 20000
						|| !Set.of( "cosine", "dotproduct", "euclidean" ).contains( field.get( "metric" ).getAsString() ) ) {
					throw new StatusException( 400, "Invalid dense vector field: " + fieldName );
				}
				denseVectors++;
			}
			else if ( type.equals( "sparse_vector" ) ) {
				requireOnly( field, "type", "description" );
				sparseVectors++;
			}
			else if ( type.equals( "string" ) ) {
				requireOnly( field, "type", "description", "full_text_search", "store_text" );
				if ( !field.has( "full_text_search" ) ) {
					throw new StatusException( 400, "The string field " + fieldName + " must declare how it is searched" );
				}
			}
		}
		if ( denseVectors > 1 || sparseVectors > 1 ) {
			throw new StatusException( 400, "An index has one dense vector slot and one sparse vector slot" );
		}
		if ( indexes.putIfAbsent( name, new Index( fields.deepCopy() ) ) != null ) {
			throw new StatusException( 409, "Index " + name + " already exists" );
		}
		return describe( name );
	}

	private JsonObject describe(String name) {
		final Index index = indexes.get( name );
		if ( index == null ) {
			throw new StatusException( 404, "Index " + name + " not found" );
		}
		final JsonObject status = new JsonObject();
		status.addProperty( "ready", true );
		status.addProperty( "state", "Ready" );
		final JsonObject deployment = new JsonObject();
		deployment.addProperty( "deployment_type", "managed" );
		deployment.addProperty( "cloud", "aws" );
		deployment.addProperty( "region", "us-east-1" );
		final JsonObject schema = new JsonObject();
		schema.add( "fields", index.fields.deepCopy() );
		final JsonObject json = new JsonObject();
		json.addProperty( "name", name );
		json.addProperty( "host", host() + "/index/" + name );
		json.add( "status", status );
		json.add( "deployment", deployment );
		json.add( "schema", schema );
		json.add( "tags", new JsonObject() );
		json.addProperty( "deletion_protection", "disabled" );
		return json;
	}

	// -------------- Documents

	private static void validateField(Index index, String field, JsonElement value) {
		if ( field.startsWith( "$" ) ) {
			throw new StatusException( 400, "Invalid field name: " + field );
		}
		final String type = index.type( field );
		if ( "dense_vector".equals( type ) ) {
			final int dimension = index.fields.getAsJsonObject( field ).get( "dimension" ).getAsInt();
			if ( !( value instanceof JsonArray array ) || array.size() != dimension ) {
				throw new StatusException( 400, "The field " + field + " requires a vector of " + dimension + " dimensions" );
			}
			for ( JsonElement element : array ) {
				if ( !( element instanceof JsonPrimitive primitive ) || !primitive.isNumber() ) {
					throw new StatusException( 400, "The field " + field + " requires numbers" );
				}
			}
		}
		else if ( "sparse_vector".equals( type ) ) {
			if ( !( value instanceof JsonObject sparse ) || !( sparse.get( "indices" ) instanceof JsonArray indices )
					|| !( sparse.get( "values" ) instanceof JsonArray values ) || sparse.size() != 2
					|| indices.isEmpty() || indices.size() > 2048 || indices.size() != values.size() ) {
				throw new StatusException( 400, "The field " + field + " requires between 1 and 2048 indices and as many values" );
			}
			for ( JsonElement sparseIndex : indices ) {
				if ( sparseIndex.getAsLong() < 0 || sparseIndex.getAsLong() > 4294967295L ) {
					throw new StatusException( 400, "Invalid index of the sparse vector: " + sparseIndex );
				}
			}
		}
		else if ( "string".equals( type ) ) {
			if ( !( value instanceof JsonPrimitive primitive ) || !primitive.isString() ) {
				throw new StatusException( 400, "The field " + field + " requires a string" );
			}
			if ( primitive.getAsString().getBytes( StandardCharsets.UTF_8 ).length > 100_000 ) {
				throw new StatusException( 400, "The field " + field + " is limited to 100 KB" );
			}
		}
		else if ( value instanceof JsonArray array ) {
			for ( JsonElement element : array ) {
				if ( !( element instanceof JsonPrimitive primitive ) || !primitive.isString() ) {
					throw new StatusException( 400, "Metadata value must be a boolean, number, string, or array of strings: " + field );
				}
			}
		}
		else if ( !( value instanceof JsonPrimitive ) ) {
			throw new StatusException( 400, "Metadata value must be a boolean, number, string, or array of strings: " + field );
		}
	}

	private static String id(JsonObject document) {
		if ( !( document.get( "_id" ) instanceof JsonPrimitive id ) || !id.isString() || id.getAsString().isEmpty()
				|| id.getAsString().length() > 512 ) {
			throw new StatusException( 400, "A document requires an _id" );
		}
		return id.getAsString();
	}

	private static JsonArray documents(JsonObject body) {
		if ( !( body.get( "documents" ) instanceof JsonArray documents ) || documents.isEmpty() || documents.size() > 1000 ) {
			throw new StatusException( 400, "Between 1 and 1000 documents are required" );
		}
		return documents;
	}

	private JsonObject upsert(Index index, String namespace, JsonObject body) {
		requireOnly( body, "documents" );
		if ( body.toString().getBytes( StandardCharsets.UTF_8 ).length > 2_000_000 ) {
			throw new StatusException( 413, "Request too large" );
		}
		final JsonArray documents = documents( body );
		for ( JsonElement element : documents ) {
			final JsonObject document = element.getAsJsonObject();
			id( document );
			boolean hasSchemaField = false;
			for ( Map.Entry<String, JsonElement> entry : document.entrySet() ) {
				if ( !entry.getKey().equals( "_id" ) ) {
					validateField( index, entry.getKey(), entry.getValue() );
					hasSchemaField |= index.fields.has( entry.getKey() );
				}
			}
			if ( !hasSchemaField ) {
				throw new StatusException( 400, "A document requires at least one field from the index schema" );
			}
		}
		final Map<String, JsonObject> stored = index.namespaces.computeIfAbsent( namespace, k -> new ConcurrentHashMap<>() );
		for ( JsonElement element : documents ) {
			stored.put( id( element.getAsJsonObject() ), element.getAsJsonObject().deepCopy() );
		}
		final JsonObject json = new JsonObject();
		json.addProperty( "upserted_count", documents.size() );
		return json;
	}

	private static List<String> ids(JsonObject body) {
		final JsonArray ids = body.getAsJsonArray( "ids" );
		if ( ids.isEmpty() || ids.size() > 1000 ) {
			throw new StatusException( 400, "Between 1 and 1000 ids are required" );
		}
		final List<String> result = new ArrayList<>();
		for ( JsonElement id : ids ) {
			result.add( id.getAsString() );
		}
		return result;
	}

	private static JsonObject filter(JsonObject body) {
		if ( !( body.get( "filter" ) instanceof JsonObject filter ) || filter.isEmpty() ) {
			throw new StatusException( 400, "An empty filter is rejected" );
		}
		return filter;
	}

	/**
	 * The filter of an update or delete, which selects the documents on metadata alone.
	 */
	private static JsonObject metadataFilter(JsonObject body) {
		final JsonObject filter = filter( body );
		if ( usesTextMatch( filter ) ) {
			throw new StatusException( 400, "Text-match operators are only supported for search and fetch" );
		}
		return filter;
	}

	private static JsonObject project(JsonObject document, JsonElement includeFields, boolean allByDefault) {
		final boolean all = includeFields instanceof JsonArray fields
				? fields.isEmpty() && allByDefault || fields.contains( new JsonPrimitive( "*" ) )
				: allByDefault;
		if ( all ) {
			return document.deepCopy();
		}
		final JsonObject result = new JsonObject();
		result.add( "_id", document.get( "_id" ) );
		if ( includeFields instanceof JsonArray fields ) {
			for ( JsonElement field : fields ) {
				if ( document.has( field.getAsString() ) ) {
					result.add( field.getAsString(), document.get( field.getAsString() ) );
				}
			}
		}
		return result;
	}

	private List<JsonObject> matching(Index index, String namespace, JsonObject filter) {
		final List<JsonObject> result = new ArrayList<>();
		// In the order of the ids
		for ( JsonObject document : new TreeMap<>( index.namespaces.getOrDefault( namespace, Map.of() ) ).values() ) {
			if ( filter == null || matches( index, document, filter ) ) {
				result.add( document );
			}
		}
		return result;
	}

	private JsonObject fetch(Index index, String namespace, JsonObject body) {
		requireOnly( body, "ids", "filter", "include_fields", "pagination_token", "limit" );
		if ( body.has( "ids" ) == body.has( "filter" ) ) {
			throw new StatusException( 400, "Exactly one of ids or filter must be specified" );
		}
		final JsonObject documents = new JsonObject();
		final JsonObject json = new JsonObject();
		if ( body.has( "ids" ) ) {
			if ( body.has( "pagination_token" ) ) {
				throw new StatusException( 400, "A pagination token is only valid together with a filter" );
			}
			final Map<String, JsonObject> stored = index.namespaces.getOrDefault( namespace, Map.of() );
			for ( String id : ids( body ) ) {
				if ( stored.containsKey( id ) ) {
					documents.add( id, project( stored.get( id ), body.get( "include_fields" ), true ) );
				}
			}
		}
		else {
			final int limit = body.has( "limit" ) ? body.get( "limit" ).getAsInt() : 100;
			if ( limit < 1 || limit > 10000 ) {
				throw new StatusException( 400, "Invalid limit" );
			}
			final List<JsonObject> matching = matching( index, namespace, filter( body ) );
			final int start = body.has( "pagination_token" ) ? Integer.parseInt( body.get( "pagination_token" ).getAsString() ) : 0;
			final int end = Math.min( matching.size(), start + limit );
			for ( JsonObject document : matching.subList( start, end ) ) {
				documents.add( id( document ), project( document, body.get( "include_fields" ), true ) );
			}
			if ( end < matching.size() ) {
				final JsonObject pagination = new JsonObject();
				pagination.addProperty( "next", Integer.toString( end ) );
				json.add( "pagination", pagination );
			}
		}
		json.add( "documents", documents );
		json.addProperty( "namespace", namespace );
		json.add( "usage", usage() );
		return json;
	}

	private static JsonObject usage() {
		final JsonObject usage = new JsonObject();
		usage.addProperty( "read_units", 1 );
		return usage;
	}

	private JsonObject list(Index index, String namespace, JsonObject body) {
		requireOnly( body, "prefix", "limit", "pagination_token" );
		final int limit = body.has( "limit" ) ? body.get( "limit" ).getAsInt() : 100;
		if ( limit < 1 || limit > 100 ) {
			throw new StatusException( 400, "Invalid limit" );
		}
		final List<JsonObject> all = matching( index, namespace, null );
		final int start = body.has( "pagination_token" ) ? Integer.parseInt( body.get( "pagination_token" ).getAsString() ) : 0;
		final int end = Math.min( all.size(), start + limit );
		final JsonArray documents = new JsonArray();
		for ( JsonObject document : all.subList( start, end ) ) {
			final JsonObject listed = new JsonObject();
			listed.add( "_id", document.get( "_id" ) );
			documents.add( listed );
		}
		final JsonObject json = new JsonObject();
		json.add( "documents", documents );
		if ( end < all.size() ) {
			final JsonObject pagination = new JsonObject();
			pagination.addProperty( "next", Integer.toString( end ) );
			json.add( "pagination", pagination );
		}
		json.addProperty( "namespace", namespace );
		json.add( "usage", usage() );
		return json;
	}

	private JsonObject search(Index index, String namespace, JsonObject body) {
		requireOnly( body, "score_by", "fusion", "top_k", "include_fields", "filter" );
		final JsonArray scoreBy = body.getAsJsonArray( "score_by" );
		final int topK = body.get( "top_k" ).getAsInt();
		if ( scoreBy.size() != 1 || topK < 1 || topK > 10000 ) {
			throw new StatusException( 400, "Invalid search" );
		}
		final JsonObject scoring = scoreBy.get( 0 ).getAsJsonObject();
		final String type = scoring.get( "type" ).getAsString();
		final boolean sparse = type.equals( "sparse_vector" );
		requireOnly( scoring, "type", "alias", "field", "fields", sparse ? "sparse_values" : "values" );
		if ( !sparse && !type.equals( "dense_vector" ) || scoring.has( "field" ) == scoring.has( "fields" ) ) {
			throw new StatusException( 400, "Invalid scoring method" );
		}
		final String field = scoring.has( "field" )
				? scoring.get( "field" ).getAsString()
				: scoring.getAsJsonArray( "fields" ).get( 0 ).getAsString();
		if ( !type.equals( index.type( field ) ) ) {
			throw new StatusException( 400, "Not a " + type + " field: " + field );
		}
		final JsonElement query = scoring.get( sparse ? "sparse_values" : "values" );
		validateField( index, field, query );
		// A sparse vector is scored by the dot product
		final String metric = sparse ? "dotproduct" : index.fields.getAsJsonObject( field ).get( "metric" ).getAsString();
		final JsonObject filter = body.get( "filter" ) instanceof JsonObject object && !object.isEmpty() ? object : null;
		final List<JsonObject> matches = new ArrayList<>();
		for ( JsonObject document : matching( index, namespace, filter ) ) {
			if ( document.get( field ) instanceof JsonArray vector ) {
				final JsonObject match = project( document, body.get( "include_fields" ), false );
				match.addProperty( "_score", score( metric, vector, query.getAsJsonArray() ) );
				matches.add( match );
			}
			else if ( document.get( field ) instanceof JsonObject vector ) {
				final JsonObject match = project( document, body.get( "include_fields" ), false );
				match.addProperty( "_score", sparseScore( vector, query.getAsJsonObject() ) );
				matches.add( match );
			}
		}
		// The smaller squared euclidean distance is the more similar one
		final Comparator<JsonObject> byScore = Comparator.comparingDouble( match -> match.get( "_score" ).getAsDouble() );
		matches.sort( metric.equals( "euclidean" ) ? byScore : byScore.reversed() );
		final JsonArray result = new JsonArray();
		for ( JsonObject match : matches.subList( 0, Math.min( topK, matches.size() ) ) ) {
			result.add( match );
		}
		final JsonObject json = new JsonObject();
		json.add( "matches", result );
		json.addProperty( "namespace", namespace );
		json.add( "usage", usage() );
		return json;
	}

	private static double sparseScore(JsonObject a, JsonObject b) {
		double dot = 0;
		final JsonArray indices = a.getAsJsonArray( "indices" );
		final JsonArray otherIndices = b.getAsJsonArray( "indices" );
		for ( int i = 0; i < indices.size(); i++ ) {
			for ( int j = 0; j < otherIndices.size(); j++ ) {
				if ( indices.get( i ).getAsLong() == otherIndices.get( j ).getAsLong() ) {
					dot += a.getAsJsonArray( "values" ).get( i ).getAsDouble() * b.getAsJsonArray( "values" ).get( j ).getAsDouble();
				}
			}
		}
		return dot;
	}

	private static double score(String metric, JsonArray a, JsonArray b) {
		double dot = 0;
		double normA = 0;
		double normB = 0;
		double squaredDistance = 0;
		for ( int i = 0; i < a.size(); i++ ) {
			final double x = a.get( i ).getAsDouble();
			final double y = b.get( i ).getAsDouble();
			dot += x * y;
			normA += x * x;
			normB += y * y;
			squaredDistance += ( x - y ) * ( x - y );
		}
		return switch ( metric ) {
			case "dotproduct" -> dot;
			case "euclidean" -> squaredDistance;
			default -> dot / ( Math.sqrt( normA ) * Math.sqrt( normB ) );
		};
	}

	private JsonObject update(Index index, String namespace, JsonObject body) {
		requireOnly( body, "documents", "filter", "set_fields", "remove_fields" );
		final JsonObject setFields = body.get( "set_fields" ) instanceof JsonObject object ? object : new JsonObject();
		final JsonArray removeFields = body.get( "remove_fields" ) instanceof JsonArray array ? array : new JsonArray();
		final Map<String, JsonObject> stored = index.namespaces.getOrDefault( namespace, Map.of() );
		final JsonObject json = new JsonObject();
		if ( body.has( "documents" ) ) {
			if ( body.has( "filter" ) || !setFields.isEmpty() || !removeFields.isEmpty() ) {
				throw new StatusException( 400, "documents can't be combined with filter, set_fields or remove_fields" );
			}
			for ( JsonElement element : documents( body ) ) {
				final JsonObject patch = element.getAsJsonObject();
				for ( Map.Entry<String, JsonElement> entry : patch.entrySet() ) {
					if ( !entry.getKey().equals( "_id" ) && !entry.getKey().equals( "_remove_fields" ) ) {
						validateField( index, entry.getKey(), entry.getValue() );
					}
				}
				final JsonObject document = stored.get( id( patch ) );
				if ( document != null ) {
					for ( Map.Entry<String, JsonElement> entry : patch.entrySet() ) {
						if ( entry.getKey().equals( "_remove_fields" ) ) {
							for ( JsonElement field : entry.getValue().getAsJsonArray() ) {
								document.remove( field.getAsString() );
							}
						}
						else {
							document.add( entry.getKey(), entry.getValue() );
						}
					}
				}
			}
		}
		else {
			final JsonObject filter = metadataFilter( body );
			if ( setFields.isEmpty() && removeFields.isEmpty() ) {
				throw new StatusException( 400, "A filter needs a non-empty set_fields or remove_fields" );
			}
			for ( String field : setFields.keySet() ) {
				if ( index.fields.has( field ) ) {
					throw new StatusException( 400, "Only metadata fields can be set by filter: " + field );
				}
				validateField( index, field, setFields.get( field ) );
			}
			for ( JsonElement field : removeFields ) {
				if ( index.fields.has( field.getAsString() ) ) {
					throw new StatusException( 400, "Only metadata fields can be removed by filter: " + field );
				}
			}
			final List<JsonObject> matching = matching( index, namespace, filter );
			for ( JsonObject document : matching ) {
				for ( Map.Entry<String, JsonElement> entry : setFields.entrySet() ) {
					document.add( entry.getKey(), entry.getValue() );
				}
				for ( JsonElement field : removeFields ) {
					document.remove( field.getAsString() );
				}
			}
			json.addProperty( "matched_records", matching.size() );
		}
		return json;
	}

	private JsonObject delete(Index index, String namespace, JsonObject body) {
		requireOnly( body, "ids", "filter", "delete_all" );
		final boolean deleteAll = body.has( "delete_all" ) && body.get( "delete_all" ).getAsBoolean();
		if ( ( body.has( "ids" ) ? 1 : 0 ) + ( body.has( "filter" ) ? 1 : 0 ) + ( deleteAll ? 1 : 0 ) != 1 ) {
			throw new StatusException( 400, "Exactly one of ids, filter, or delete_all must be specified" );
		}
		final Map<String, JsonObject> stored = index.namespaces.get( namespace );
		final JsonObject json = new JsonObject();
		if ( deleteAll ) {
			if ( stored == null ) {
				throw new StatusException( 404, "Namespace not found" );
			}
			stored.clear();
		}
		else if ( body.has( "ids" ) ) {
			for ( String id : ids( body ) ) {
				if ( stored != null ) {
					stored.remove( id );
				}
			}
		}
		else {
			final List<JsonObject> matching = matching( index, namespace, metadataFilter( body ) );
			for ( JsonObject document : matching ) {
				stored.remove( id( document ) );
			}
			json.addProperty( "matched_records", matching.size() );
		}
		return json;
	}

	// -------------- Filters

	private static boolean matches(Index index, JsonObject document, JsonObject filter) {
		for ( Map.Entry<String, JsonElement> entry : filter.entrySet() ) {
			final String key = entry.getKey();
			final boolean result;
			if ( key.equals( "$and" ) || key.equals( "$or" ) ) {
				final JsonArray operands = entry.getValue().getAsJsonArray();
				if ( operands.isEmpty() ) {
					throw new StatusException( 400, key + " requires operands" );
				}
				boolean combined = key.equals( "$and" );
				for ( JsonElement operand : operands ) {
					final boolean operandResult = matches( index, document, operand.getAsJsonObject() );
					combined = key.equals( "$and" ) ? combined && operandResult : combined || operandResult;
				}
				result = combined;
			}
			else if ( key.equals( "$not" ) ) {
				result = !matches( index, document, entry.getValue().getAsJsonObject() );
			}
			else if ( key.startsWith( "$" ) ) {
				throw new StatusException( 400, "Unsupported operator: " + key );
			}
			else if ( index.fields.has( key ) ) {
				// Only a text-match operator can refer to a field of the schema, which has to be a text field
				if ( !"string".equals( index.type( key ) ) || !( entry.getValue() instanceof JsonObject operators )
						|| operators.size() != 1 || !isTextMatch( operators.keySet().iterator().next() ) ) {
					throw new StatusException( 400, "A filter can only refer to metadata, but " + key + " is a field of the schema" );
				}
				final String operator = operators.keySet().iterator().next();
				if ( !( operators.get( operator ) instanceof JsonPrimitive query ) || !query.isString() ) {
					throw new StatusException( 400, operator + " requires a string" );
				}
				result = document.get( key ) instanceof JsonPrimitive text
						&& textMatches( operator, tokens( text.getAsString() ), tokens( query.getAsString() ) );
			}
			else {
				result = matches( document.get( key ), entry.getValue() );
			}
			if ( !result ) {
				return false;
			}
		}
		return true;
	}

	private static boolean isTextMatch(String operator) {
		return operator.equals( "$match_phrase" ) || operator.equals( "$match_all" ) || operator.equals( "$match_any" );
	}

	private static boolean usesTextMatch(JsonElement filter) {
		if ( filter instanceof JsonObject object ) {
			for ( Map.Entry<String, JsonElement> entry : object.entrySet() ) {
				if ( isTextMatch( entry.getKey() ) || usesTextMatch( entry.getValue() ) ) {
					return true;
				}
			}
		}
		else if ( filter instanceof JsonArray array ) {
			for ( JsonElement element : array ) {
				if ( usesTextMatch( element ) ) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Splits a text into lowercase words, which is a simplification of the analyzer of Pinecone, that also stems the words.
	 */
	private static List<String> tokens(String text) {
		final List<String> tokens = new ArrayList<>();
		for ( String token : text.toLowerCase( Locale.ROOT ).split( "[^\\p{L}\\p{N}]+" ) ) {
			if ( !token.isEmpty() ) {
				tokens.add( token );
			}
		}
		return tokens;
	}

	private static boolean textMatches(String operator, List<String> text, List<String> query) {
		if ( query.isEmpty() ) {
			return false;
		}
		return switch ( operator ) {
			case "$match_phrase" -> Collections.indexOfSubList( text, query ) != -1;
			case "$match_all" -> text.containsAll( query );
			default -> !Collections.disjoint( text, query );
		};
	}

	private static boolean matches(JsonElement value, JsonElement condition) {
		if ( !( condition instanceof JsonObject operators ) ) {
			// The short form of $eq
			return equal( value, primitive( condition ) );
		}
		if ( operators.isEmpty() ) {
			throw new StatusException( 400, "A condition requires an operator" );
		}
		for ( Map.Entry<String, JsonElement> entry : operators.entrySet() ) {
			final JsonElement operand = entry.getValue();
			final boolean result = switch ( entry.getKey() ) {
				case "$eq" -> equal( value, primitive( operand ) );
				case "$ne" -> !equal( value, primitive( operand ) );
				case "$gt" -> compare( value, operand ) > 0;
				case "$gte" -> compare( value, operand ) >= 0;
				case "$lt" -> compare( value, operand ) < 0 && compare( value, operand ) != Integer.MIN_VALUE;
				case "$lte" -> compare( value, operand ) <= 0 && compare( value, operand ) != Integer.MIN_VALUE;
				case "$in" -> in( value, operand );
				case "$nin" -> !in( value, operand );
				case "$exists" -> {
					if ( !( operand instanceof JsonPrimitive primitive ) || !primitive.isBoolean() ) {
						throw new StatusException( 400, "$exists requires a boolean" );
					}
					yield ( value != null ) == primitive.getAsBoolean();
				}
				default -> throw new StatusException( 400, "Unsupported operator: " + entry.getKey() );
			};
			if ( !result ) {
				return false;
			}
		}
		return true;
	}

	private static JsonPrimitive primitive(JsonElement operand) {
		if ( !( operand instanceof JsonPrimitive primitive ) ) {
			throw new StatusException( 400, "The operand must be a string, number or boolean, but got: " + operand );
		}
		return primitive;
	}

	private static boolean in(JsonElement value, JsonElement operand) {
		if ( !( operand instanceof JsonArray array ) || array.isEmpty() ) {
			throw new StatusException( 400, "The operand must be a non-empty array" );
		}
		for ( JsonElement element : array ) {
			if ( equal( value, primitive( element ) ) ) {
				return true;
			}
		}
		return false;
	}

	// A list matches if one of its elements matches
	private static boolean equal(JsonElement value, JsonPrimitive operand) {
		if ( value instanceof JsonArray array ) {
			for ( JsonElement element : array ) {
				if ( equal( element, operand ) ) {
					return true;
				}
			}
			return false;
		}
		if ( !( value instanceof JsonPrimitive primitive ) ) {
			return false;
		}
		if ( primitive.isNumber() && operand.isNumber() ) {
			return primitive.getAsDouble() == operand.getAsDouble();
		}
		return primitive.isString() == operand.isString() && primitive.isBoolean() == operand.isBoolean()
				&& primitive.getAsString().equals( operand.getAsString() );
	}

	// Integer.MIN_VALUE if the values are not comparable, which is smaller than any result
	private static int compare(JsonElement value, JsonElement operand) {
		if ( !( operand instanceof JsonPrimitive operandPrimitive ) || !operandPrimitive.isNumber() ) {
			throw new StatusException( 400, "A range comparison requires a number, but got: " + operand );
		}
		if ( !( value instanceof JsonPrimitive primitive ) || !primitive.isNumber() ) {
			return Integer.MIN_VALUE;
		}
		return Double.compare( primitive.getAsDouble(), operandPrimitive.getAsDouble() );
	}
}
