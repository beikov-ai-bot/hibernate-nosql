/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import org.hibernate.chroma.jdbc.ChromaJsonHelper;
import org.hibernate.chroma.jdbc.ChromaArrayValue;
import org.hibernate.chroma.jdbc.ChromaBooleanValue;
import org.hibernate.chroma.jdbc.ChromaNullValue;
import org.hibernate.chroma.jdbc.ChromaNumberValue;
import org.hibernate.chroma.jdbc.ChromaOperator;
import org.hibernate.chroma.jdbc.ChromaParameterValue;
import org.hibernate.chroma.jdbc.ChromaStringValue;
import org.hibernate.chroma.jdbc.ChromaValue;
import org.hibernate.chroma.jdbc.AbstractChromaAdd;
import org.hibernate.chroma.jdbc.AbstractChromaDataStatement;
import org.hibernate.chroma.jdbc.AbstractChromaFilterableStatement;
import org.hibernate.chroma.jdbc.AbstractChromaQuery;
import org.hibernate.chroma.jdbc.ChromaCreateCollection;
import org.hibernate.chroma.jdbc.ChromaDelete;
import org.hibernate.chroma.jdbc.ChromaDistanceFilter;
import org.hibernate.chroma.jdbc.ChromaDropCollection;
import org.hibernate.chroma.jdbc.ChromaGet;
import org.hibernate.chroma.jdbc.ChromaQuery;
import org.hibernate.chroma.jdbc.ChromaTruncateCollection;
import org.hibernate.chroma.jdbc.ChromaUpdate;
import org.hibernate.chroma.jdbc.ChromaUpsert;
import org.hibernate.sql.spi.StringBuilderSqlAppender;
import org.hibernate.type.descriptor.DateTimeUtils;
import org.hibernate.type.descriptor.java.PrimitiveByteArrayJavaType;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLClientInfoException;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLWarning;
import java.sql.SQLXML;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Struct;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import static org.hibernate.chroma.jdbc.ChromaJsonHelper.DISTANCE_FIELD_PREFIX;
import static org.hibernate.chroma.jdbc.ChromaJsonHelper.DOCUMENT_KEY;
import static org.hibernate.chroma.jdbc.ChromaJsonHelper.EMBEDDING_KEY;
import static org.hibernate.chroma.jdbc.ChromaJsonHelper.ID_KEY;

/**
 * A JDBC connection that talks to the Chroma v2 REST API through the JDK {@link HttpClient}.
 */
public class ChromaConnection implements Connection {

	private static final TimeZone GMT = TimeZone.getTimeZone( "GMT" );
	private static final int ID_CHUNK_SIZE = 1000;
	private static final String AND_OPERATOR = "$and";
	private static final String OR_OPERATOR = "$or";

	final HttpClient client;
	final String url;
	final String userName;
	private final String apiUrl;
	private final String databaseUrl;
	private final String apiKey;
	private final boolean collectionCache;
	// Empty if the collection information is not cached
	private final Map<String, CollectionInfo> collections;
	private volatile boolean closed;

	public ChromaConnection(
			HttpClient client,
			String url,
			String serverUrl,
			String tenant,
			String database,
			String apiKey,
			boolean collectionCache) {
		this.client = client;
		this.url = url;
		this.userName = tenant;
		this.apiUrl = serverUrl + "/api/v2";
		this.databaseUrl = apiUrl + "/tenants/" + encode( tenant ) + "/databases/" + encode( database );
		this.apiKey = apiKey;
		this.collectionCache = collectionCache;
		this.collections = collectionCache
				? COLLECTIONS.computeIfAbsent( databaseUrl, k -> new ConcurrentHashMap<>() )
				: Map.of();
	}

	/**
	 * The information about a collection that is needed to run statements against it.
	 *
	 * @param id The id of the collection, which the record operations require
	 * @param space The distance metric of the collection, or null if the server does not report it
	 */
	private record CollectionInfo(String id, String space) {
	}

	// The collection information by database URL and collection name, which is shared by all connections
	// to a database, since looking it up requires a request
	private static final Map<String, Map<String, CollectionInfo>> COLLECTIONS = new ConcurrentHashMap<>();

	private static String encode(String pathSegment) {
		return URLEncoder.encode( pathSegment, StandardCharsets.UTF_8 ).replace( "+", "%20" );
	}

	// -------------- HTTP

	private static class ChromaHttpException extends SQLException {
		final int statusCode;

		ChromaHttpException(int statusCode, String message) {
			super( message );
			this.statusCode = statusCode;
		}
	}

	private JsonElement send(String method, String requestUrl, JsonElement body) throws SQLException {
		checkClosed();
		final HttpRequest.Builder builder = HttpRequest.newBuilder( URI.create( requestUrl ) )
				.header( "Accept", "application/json" );
		if ( apiKey != null && !apiKey.isEmpty() ) {
			builder.header( "x-chroma-token", apiKey );
		}
		if ( body == null ) {
			builder.method( method, HttpRequest.BodyPublishers.noBody() );
		}
		else {
			builder.header( "Content-Type", "application/json" );
			builder.method( method, HttpRequest.BodyPublishers.ofString( ChromaJsonHelper.toJson( body ) ) );
		}
		final HttpResponse<String> response;
		try {
			response = client.send( builder.build(), HttpResponse.BodyHandlers.ofString( StandardCharsets.UTF_8 ) );
		}
		catch (IOException e) {
			throw new SQLException( "Chroma request failed: " + method + " " + requestUrl, e );
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SQLException( "Chroma request was interrupted: " + method + " " + requestUrl, e );
		}
		final String responseBody = response.body();
		if ( response.statusCode() >= 400 ) {
			throw new ChromaHttpException( response.statusCode(), errorMessage( response.statusCode(), responseBody ) );
		}
		if ( responseBody == null || responseBody.isBlank() ) {
			return JsonNull.INSTANCE;
		}
		try {
			return ChromaJsonHelper.parse( responseBody );
		}
		catch (JsonParseException e) {
			throw new SQLException( "Chroma returned an invalid response: " + responseBody, e );
		}
	}

	private static String errorMessage(int statusCode, String responseBody) {
		String message = responseBody;
		try {
			if ( ChromaJsonHelper.parse( responseBody ) instanceof JsonObject object && object.has( "message" ) ) {
				message = object.get( "message" ).getAsString();
				if ( object.has( "error" ) ) {
					message = object.get( "error" ).getAsString() + ": " + message;
				}
			}
		}
		catch (RuntimeException e) {
			// Use the raw response body
		}
		return "Chroma request failed with status " + statusCode + ": " + message;
	}

	String serverVersion() throws SQLException {
		return send( "GET", apiUrl + "/version", null ).getAsString();
	}

	/**
	 * Returns the information about a collection, which is fetched from the server if it is not known yet.
	 */
	private CollectionInfo collection(String collectionName) throws SQLException {
		final CollectionInfo collection = collections.get( collectionName );
		if ( collection != null ) {
			return collection;
		}
		final JsonElement response = send( "GET", databaseUrl + "/collections/" + encode( collectionName ), null );
		return registerCollection( collectionName, response.getAsJsonObject() );
	}

	private void evict(String collectionName, CollectionInfo collection) {
		if ( collectionCache ) {
			collections.remove( collectionName, collection );
		}
	}

	private CollectionInfo registerCollection(String collectionName, JsonObject json) {
		String space = null;
		if ( json.get( "configuration_json" ) instanceof JsonObject configuration ) {
			// The distance metric is part of the configuration of the vector index, which is either HNSW or SPANN
			for ( String indexType : List.of( "hnsw", "spann" ) ) {
				if ( configuration.get( indexType ) instanceof JsonObject index
						&& index.get( "space" ) instanceof JsonPrimitive spacePrimitive ) {
					space = spacePrimitive.getAsString();
				}
			}
		}
		final CollectionInfo collection = new CollectionInfo( json.get( "id" ).getAsString(), space );
		if ( collectionCache ) {
			collections.put( collectionName, collection );
		}
		return collection;
	}

	/**
	 * Chroma computes distances with the metric that the collection was created with,
	 * so a search that expects a different metric would silently produce wrong distances.
	 */
	private void validateSpace(ChromaQuery definition, CollectionInfo collection) throws SQLException {
		if ( !matchesSpace( definition, collection ) ) {
			throw new SQLException( "The vector search requires the metric [" + definition.getSpace() + "], but the collection ["
					+ definition.getCollection() + "] uses the metric [" + collection.space() + "]" );
		}
	}

	private static boolean matchesSpace(ChromaQuery definition, CollectionInfo collection) {
		final String expectedSpace = definition.getSpace();
		return expectedSpace == null || collection.space() == null || expectedSpace.equals( collection.space() );
	}

	private JsonElement collectionRequest(String collectionName, String operation, JsonElement body) throws SQLException {
		return collectionRequest( collectionName, operation, body, null );
	}

	private JsonElement collectionRequest(String collectionName, String operation, JsonElement body, ChromaQuery query)
			throws SQLException {
		CollectionInfo cached = collections.get( collectionName );
		if ( cached != null && query != null && !matchesSpace( query, cached ) ) {
			// The collection might have been created again with a different metric by something else
			evict( collectionName, cached );
			cached = null;
		}
		try {
			return collectionRequest( cached != null ? cached : collection( collectionName ), operation, body, query );
		}
		catch (ChromaHttpException e) {
			if ( cached != null && e.statusCode == 404 ) {
				// The collection might have been dropped and created again by something else
				evict( collectionName, cached );
				return collectionRequest( collection( collectionName ), operation, body, query );
			}
			throw e;
		}
	}

	private JsonElement collectionRequest(CollectionInfo collection, String operation, JsonElement body, ChromaQuery query)
			throws SQLException {
		if ( query != null ) {
			validateSpace( query, collection );
		}
		return send(
				body == null ? "GET" : "POST",
				databaseUrl + "/collections/" + collection.id() + "/" + operation,
				body
		);
	}

	List<String> collectionNames() throws SQLException {
		final List<String> names = new ArrayList<>();
		int offset = 0;
		while ( true ) {
			final JsonArray collections = send(
					"GET",
					databaseUrl + "/collections?limit=" + ID_CHUNK_SIZE + "&offset=" + offset,
					null
			).getAsJsonArray();
			for ( JsonElement collection : collections ) {
				names.add( collection.getAsJsonObject().get( "name" ).getAsString() );
			}
			if ( collections.size() < ID_CHUNK_SIZE ) {
				return names;
			}
			offset += collections.size();
		}
	}

	// -------------- Schema operations

	void createCollection(ChromaCreateCollection definition) throws SQLException {
		final JsonObject body = new JsonObject();
		body.addProperty( "name", definition.getCollection() );
		if ( definition.getSpace() != null ) {
			final JsonObject hnsw = new JsonObject();
			hnsw.addProperty( "space", definition.getSpace() );
			final JsonObject configuration = new JsonObject();
			configuration.add( "hnsw", hnsw );
			body.add( "configuration", configuration );
		}
		registerCollection( definition.getCollection(), send( "POST", databaseUrl + "/collections", body ).getAsJsonObject() );
	}

	void dropCollection(ChromaDropCollection definition) throws SQLException {
		if ( collectionCache ) {
			collections.remove( definition.getCollection() );
		}
		try {
			send( "DELETE", databaseUrl + "/collections/" + encode( definition.getCollection() ), null );
		}
		catch (ChromaHttpException e) {
			if ( e.statusCode != 404 ) {
				throw e;
			}
			// Dropping a collection that does not exist is not an error
		}
	}

	int truncateCollection(ChromaTruncateCollection definition) throws SQLException {
		final JsonObject body = new JsonObject();
		body.add( "where", matchAll() );
		return deletedCount( collectionRequest( definition.getCollection(), "delete", body ), null );
	}

	// -------------- Data manipulation

	int executeAdd(AbstractChromaAdd definition, List<Object[]> parameterValueSets) throws SQLException {
		// An upsert merges the metadata of an existing record, so a null value is needed to remove a key
		final boolean upsert = definition instanceof ChromaUpsert;
		final JsonArray ids = new JsonArray();
		final JsonArray embeddings = new JsonArray();
		final JsonArray documents = new JsonArray();
		final JsonArray metadatas = new JsonArray();
		boolean hasDocuments = false;
		boolean hasMetadatas = false;
		for ( Object[] parameterValues : parameterValueSets ) {
			for ( Map<String, ChromaValue> record : definition.getRecords() ) {
				JsonElement id = null;
				JsonElement embedding = null;
				JsonElement document = JsonNull.INSTANCE;
				JsonObject metadata = null;
				for ( Map.Entry<String, ChromaValue> entry : record.entrySet() ) {
					final String column = entry.getKey();
					final JsonElement value = resolve( column, entry.getValue(), definition, parameterValues );
					if ( column.equals( ID_KEY ) ) {
						id = idValue( value );
					}
					else if ( column.equals( EMBEDDING_KEY ) ) {
						embedding = value;
					}
					else if ( column.equals( DOCUMENT_KEY ) ) {
						document = value;
					}
					else {
						final boolean present = !isAbsent( value );
						if ( present || upsert ) {
							if ( metadata == null ) {
								metadata = new JsonObject();
							}
							// Chroma has no null metadata values, so null is represented through the absence of the key
							metadata.add( column, present ? value : JsonNull.INSTANCE );
						}
					}
				}
				if ( id == null ) {
					throw new SQLException( "No value for [" + ID_KEY
							+ "] in a record of the collection [" + definition.getCollection() + "] given" );
				}
				if ( embedding == null || embedding.isJsonNull() ) {
					throw new SQLException( "No value for [" + EMBEDDING_KEY + "] in a record of the collection ["
							+ definition.getCollection() + "] given, but Chroma requires an embedding for every record" );
				}
				if ( isAbsent( document ) && record.containsKey( DOCUMENT_KEY ) ) {
					// Store an empty document, which is read as null, since a filter with a negated operator
					// can exclude the empty document, but not a missing document.
					// Also, Chroma retains the document of an existing record for a null document on upsert
					document = new JsonPrimitive( "" );
				}
				ids.add( id );
				embeddings.add( embedding );
				documents.add( document );
				metadatas.add( metadata == null ? JsonNull.INSTANCE : metadata );
				hasDocuments = hasDocuments || !document.isJsonNull();
				hasMetadatas = hasMetadatas || metadata != null;
			}
		}
		final JsonObject body = new JsonObject();
		body.add( "ids", ids );
		body.add( "embeddings", embeddings );
		if ( hasDocuments ) {
			body.add( "documents", documents );
		}
		if ( hasMetadatas ) {
			body.add( "metadatas", metadatas );
		}
		collectionRequest( definition.getCollection(), upsert ? "upsert" : "add", body );
		return ids.size();
	}

	int executeUpdate(ChromaUpdate definition, Object[] parameterValues) throws SQLException {
		final JsonArray ids = new JsonArray();
		final JsonArray embeddings = new JsonArray();
		final JsonArray documents = new JsonArray();
		final JsonArray metadatas = new JsonArray();
		boolean hasEmbeddings = false;
		boolean hasDocuments = false;
		boolean hasMetadatas = false;
		// The ids to apply the record to, in case the record itself has no id
		List<String> targetIds = null;
		for ( Map<String, ChromaValue> record : definition.getRecords() ) {
			JsonElement id = null;
			JsonElement embedding = null;
			JsonElement document = null;
			JsonObject metadata = null;
			for ( Map.Entry<String, ChromaValue> entry : record.entrySet() ) {
				final String column = entry.getKey();
				final JsonElement value = resolve( column, entry.getValue(), definition, parameterValues );
				if ( column.equals( ID_KEY ) ) {
					id = idValue( value );
				}
				else if ( column.equals( EMBEDDING_KEY ) ) {
					embedding = value;
				}
				else if ( column.equals( DOCUMENT_KEY ) ) {
					document = value;
				}
				else {
					if ( metadata == null ) {
						metadata = new JsonObject();
					}
					// A null value removes the key from the metadata
					metadata.add( column, isAbsent( value ) ? JsonNull.INSTANCE : value );
				}
			}
			if ( document != null && isAbsent( document ) ) {
				// Chroma retains the document for a null document, so store an empty document, which is read as null
				document = new JsonPrimitive( "" );
			}
			if ( embedding != null && embedding.isJsonNull() ) {
				throw new SQLException( "The [" + EMBEDDING_KEY + "] of a record of the collection ["
						+ definition.getCollection() + "] can't be set to null, since Chroma requires an embedding for every record" );
			}
			final List<String> recordIds;
			if ( id != null ) {
				recordIds = List.of( id.getAsString() );
			}
			else {
				if ( targetIds == null ) {
					targetIds = determineTargetIds( definition, parameterValues );
				}
				recordIds = targetIds;
			}
			for ( String recordId : recordIds ) {
				ids.add( recordId );
				embeddings.add( embedding == null ? JsonNull.INSTANCE : embedding );
				documents.add( document == null ? JsonNull.INSTANCE : document );
				metadatas.add( metadata == null ? JsonNull.INSTANCE : metadata );
			}
			hasEmbeddings = hasEmbeddings || embedding != null;
			hasDocuments = hasDocuments || document != null;
			hasMetadatas = hasMetadatas || metadata != null;
		}
		if ( ids.isEmpty() ) {
			return 0;
		}
		final JsonObject body = new JsonObject();
		body.add( "ids", ids );
		if ( hasEmbeddings ) {
			body.add( "embeddings", embeddings );
		}
		if ( hasDocuments ) {
			body.add( "documents", documents );
		}
		if ( hasMetadatas ) {
			body.add( "metadatas", metadatas );
		}
		collectionRequest( definition.getCollection(), "update", body );
		return ids.size();
	}

	private List<String> determineTargetIds(AbstractChromaFilterableStatement definition, Object[] parameterValues)
			throws SQLException {
		final JsonArray ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		if ( ids != null && where == null ) {
			final List<String> result = new ArrayList<>( ids.size() );
			for ( JsonElement id : ids ) {
				result.add( id.getAsString() );
			}
			return result;
		}
		return fetchIds( definition.getCollection(), ids, where );
	}

	int executeDelete(ChromaDelete definition, Object[] parameterValues) throws SQLException {
		final JsonArray ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		if ( ids != null && ids.isEmpty() ) {
			return 0;
		}
		final JsonObject body = new JsonObject();
		if ( ids != null ) {
			body.add( "ids", ids );
		}
		// Chroma requires ids or a filter to delete records. Also, without a filter, it reports the number
		// of given ids instead of the number of deleted records, so use a filter that matches every record
		body.add( "where", where != null ? where : matchAll() );
		return deletedCount( collectionRequest( definition.getCollection(), "delete", body ), ids );
	}

	private static JsonObject matchAll() {
		// A negative operator also matches the records that lack the key
		return predicate( ChromaJsonHelper.ABSENT_METADATA_KEY, "$ne", new JsonPrimitive( "" ) );
	}

	private static int deletedCount(JsonElement response, JsonArray ids) {
		if ( response instanceof JsonObject object && object.get( "deleted" ) instanceof JsonPrimitive deleted ) {
			return deleted.getAsInt();
		}
		return ids == null ? 0 : ids.size();
	}

	private List<String> fetchIds(String collectionName, JsonArray ids, JsonElement where) throws SQLException {
		final List<String> result = new ArrayList<>();
		int offset = 0;
		while ( true ) {
			final JsonObject body = new JsonObject();
			if ( ids != null ) {
				body.add( "ids", ids );
			}
			if ( where != null ) {
				body.add( "where", where );
			}
			body.add( "include", new JsonArray() );
			body.addProperty( "limit", ID_CHUNK_SIZE );
			body.addProperty( "offset", offset );
			final JsonObject response = collectionRequest( collectionName, "get", body ).getAsJsonObject();
			final JsonArray fetchedIds = response.getAsJsonArray( "ids" );
			for ( JsonElement fetchedId : fetchedIds ) {
				result.add( fetchedId.getAsString() );
			}
			if ( fetchedIds.size() < ID_CHUNK_SIZE ) {
				return result;
			}
			offset += fetchedIds.size();
		}
	}

	// -------------- Queries

	/**
	 * The result of a query, with one value per field for every row.
	 */
	record QueryResult(List<String> fields, List<Object[]> rows) {
	}

	QueryResult executeGet(ChromaGet definition, Object[] parameterValues) throws SQLException {
		final JsonArray ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		if ( definition.isCount() ) {
			final long count;
			if ( ids != null && ids.isEmpty() ) {
				count = 0;
			}
			else if ( ids == null && where == null ) {
				count = collectionRequest( definition.getCollection(), "count", null ).getAsLong();
			}
			else {
				count = fetchIds( definition.getCollection(), ids, where ).size();
			}
			return new QueryResult( countFields( definition ), List.<Object[]>of( new Object[] { count } ) );
		}
		if ( ids != null && ids.isEmpty() ) {
			return new QueryResult( definition.getFields() == null ? List.of() : definition.getFields(), List.of() );
		}
		final JsonObject body = new JsonObject();
		if ( ids != null ) {
			body.add( "ids", ids );
		}
		if ( where != null ) {
			body.add( "where", where );
		}
		body.add( "include", include( definition, false ) );
		if ( definition.getLimit() != null ) {
			body.addProperty( "limit", definition.getLimit() );
		}
		if ( definition.getOffset() != null ) {
			body.addProperty( "offset", definition.getOffset() );
		}
		final JsonObject response = collectionRequest( definition.getCollection(), "get", body ).getAsJsonObject();
		return toResult(
				definition,
				response.getAsJsonArray( "ids" ),
				array( response, "metadatas" ),
				array( response, "documents" ),
				array( response, "embeddings" ),
				null,
				0,
				null,
				parameterValues
		);
	}

	QueryResult executeQuery(ChromaQuery definition, Object[] parameterValues) throws SQLException {
		final JsonArray ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		final JsonElement queryEmbedding = resolve( definition.getQueryEmbedding(), parameterValues );
		if ( !queryEmbedding.isJsonArray() ) {
			throw new SQLException( "A nearest neighbor search requires a query embedding" );
		}
		if ( ids != null && ids.isEmpty() ) {
			return new QueryResult( definition.getFields() == null ? List.of() : definition.getFields(), List.of() );
		}
		final long offset = definition.getOffset() == null ? 0 : definition.getOffset();
		boolean prefixFilter = true;
		if ( definition.getDistanceFilters() != null ) {
			for ( ChromaDistanceFilter distanceFilter : definition.getDistanceFilters() ) {
				prefixFilter = prefixFilter && isPrefixFilter( definition.getDistanceFunction(), distanceFilter.operator() );
			}
		}
		// Chroma requires the amount of nearest neighbors to return and accepts more than the collection contains,
		// so in order to consider all records, the maximum is requested
		final long resultCount = definition.getLimit() != null && prefixFilter
				? Math.min( definition.getLimit() + offset, Integer.MAX_VALUE )
				: Integer.MAX_VALUE;
		final JsonArray queryEmbeddings = new JsonArray();
		queryEmbeddings.add( queryEmbedding );
		final JsonObject body = new JsonObject();
		body.add( "query_embeddings", queryEmbeddings );
		body.addProperty( "n_results", resultCount );
		if ( ids != null ) {
			body.add( "ids", ids );
		}
		if ( where != null ) {
			body.add( "where", where );
		}
		body.add( "include", include( definition, true ) );
		final JsonObject response = collectionRequest( definition.getCollection(), "query", body, definition ).getAsJsonObject();
		return toResult(
				definition,
				response.getAsJsonArray( "ids" ).get( 0 ).getAsJsonArray(),
				firstArray( response, "metadatas" ),
				firstArray( response, "documents" ),
				firstArray( response, "embeddings" ),
				firstArray( response, "distances" ),
				offset,
				definition.getLimit(),
				parameterValues
		);
	}

	private static boolean isPrefixFilter(String distanceFunction, ChromaOperator operator) {
		// Chroma returns records ordered by ascending distance, so a filter that only cuts off
		// the far end of the result can safely be applied on the nearest N records
		return "inner_product".equals( distanceFunction )
				? operator == ChromaOperator.GT || operator == ChromaOperator.GTE
				: operator == ChromaOperator.LT || operator == ChromaOperator.LTE;
	}

	private static List<String> countFields(AbstractChromaQuery definition) {
		return definition.getFields() == null || definition.getFields().isEmpty()
				? List.of( "count" )
				: definition.getFields();
	}

	private static JsonArray array(JsonObject response, String name) {
		return response.get( name ) instanceof JsonArray array ? array : null;
	}

	private static JsonArray firstArray(JsonObject response, String name) {
		return response.get( name ) instanceof JsonArray array && !array.isEmpty()
				&& array.get( 0 ) instanceof JsonArray first ? first : null;
	}

	private static JsonArray include(AbstractChromaQuery definition, boolean distances) {
		final JsonArray include = new JsonArray();
		final List<String> fields = definition.getFields();
		boolean metadatas = fields == null;
		boolean documents = fields == null;
		boolean embeddings = fields == null;
		if ( fields != null ) {
			for ( String field : fields ) {
				if ( field.equals( DOCUMENT_KEY ) ) {
					documents = true;
				}
				else if ( field.equals( EMBEDDING_KEY ) ) {
					embeddings = true;
				}
				else if ( !field.equals( ID_KEY ) && !field.startsWith( DISTANCE_FIELD_PREFIX ) ) {
					metadatas = true;
				}
			}
		}
		if ( metadatas ) {
			include.add( "metadatas" );
		}
		if ( documents ) {
			include.add( "documents" );
		}
		if ( embeddings ) {
			include.add( "embeddings" );
		}
		if ( distances ) {
			include.add( "distances" );
		}
		return include;
	}

	private QueryResult toResult(
			AbstractChromaQuery definition,
			JsonArray ids,
			JsonArray metadatas,
			JsonArray documents,
			JsonArray embeddings,
			JsonArray distances,
			long offset,
			Long limit,
			Object[] parameterValues) throws SQLException {
		List<String> fields = definition.getFields();
		if ( fields == null ) {
			// Without a field list, expose everything that was returned
			final TreeSet<String> metadataKeys = new TreeSet<>();
			if ( metadatas != null ) {
				for ( JsonElement metadata : metadatas ) {
					if ( metadata instanceof JsonObject object ) {
						metadataKeys.addAll( object.keySet() );
					}
				}
			}
			fields = new ArrayList<>( metadataKeys.size() + 3 );
			fields.add( ID_KEY );
			fields.addAll( metadataKeys );
			fields.add( DOCUMENT_KEY );
			fields.add( EMBEDDING_KEY );
		}
		// Determine what every field refers to upfront, to avoid comparing names for every row
		final int fieldCount = fields.size();
		final int[] fieldKinds = new int[fieldCount];
		final DistanceFunction[] fieldDistanceFunctions = new DistanceFunction[fieldCount];
		// The values that represent null, for the metadata fields that have one
		final JsonElement[] fieldNullValues = new JsonElement[fieldCount];
		final Map<String, ChromaValue> nullValues = definition.getNullValues();
		for ( int j = 0; j < fieldCount; j++ ) {
			final String field = fields.get( j );
			if ( field.equals( ID_KEY ) ) {
				fieldKinds[j] = ID_FIELD;
			}
			else if ( field.startsWith( DISTANCE_FIELD_PREFIX ) ) {
				fieldKinds[j] = DISTANCE_FIELD;
				fieldDistanceFunctions[j] = DistanceFunction.of( field.substring( DISTANCE_FIELD_PREFIX.length() ) );
			}
			else if ( field.equals( DOCUMENT_KEY ) ) {
				fieldKinds[j] = DOCUMENT_FIELD;
			}
			else if ( field.equals( EMBEDDING_KEY ) ) {
				fieldKinds[j] = EMBEDDING_FIELD;
			}
			else {
				fieldKinds[j] = METADATA_FIELD;
				if ( nullValues != null && nullValues.containsKey( field ) ) {
					fieldNullValues[j] = resolve( nullValues.get( field ), parameterValues );
				}
			}
		}
		final ChromaQuery search = definition instanceof ChromaQuery query ? query : null;
		final List<ChromaDistanceFilter> distanceFilters = search == null ? null : search.getDistanceFilters();
		final double[] distanceFilterValues;
		final DistanceFunction filterDistanceFunction;
		if ( distanceFilters == null ) {
			distanceFilterValues = null;
			filterDistanceFunction = null;
		}
		else {
			filterDistanceFunction = DistanceFunction.of( search.getDistanceFunction() );
			distanceFilterValues = new double[distanceFilters.size()];
			for ( int i = 0; i < distanceFilterValues.length; i++ ) {
				distanceFilterValues[i] = resolve( distanceFilters.get( i ).value(), parameterValues ).getAsDouble();
			}
		}
		final List<Object[]> rows = new ArrayList<>( ids.size() );
		long skipped = 0;
		for ( int i = 0; i < ids.size(); i++ ) {
			final Double rawDistance = distances == null || distances.get( i ).isJsonNull()
					? null
					: distances.get( i ).getAsDouble();
			if ( distanceFilters != null && !matches(
					filterDistanceFunction.distance( rawDistance ),
					distanceFilters,
					distanceFilterValues
			) ) {
				continue;
			}
			if ( skipped < offset ) {
				skipped++;
				continue;
			}
			if ( limit != null && rows.size() >= limit ) {
				break;
			}
			final JsonObject metadata = metadatas != null && metadatas.get( i ) instanceof JsonObject object
					? object
					: null;
			final Object[] row = new Object[fieldCount];
			for ( int j = 0; j < fieldCount; j++ ) {
				switch ( fieldKinds[j] ) {
					case ID_FIELD:
						row[j] = ids.get( i ).getAsString();
						break;
					case DISTANCE_FIELD:
						row[j] = fieldDistanceFunctions[j].distance( rawDistance );
						break;
					case DOCUMENT_FIELD:
						// A null document is stored as empty document, since Chroma can't remove a document
						row[j] = documents == null || isEmptyString( documents.get( i ) )
								? null
								: toJavaValue( documents.get( i ) );
						break;
					case EMBEDDING_FIELD:
						row[j] = embeddings == null ? null : toFloatArray( embeddings.get( i ) );
						break;
					default:
						final JsonElement value = metadata == null ? null : metadata.get( fields.get( j ) );
						row[j] = value == null || value.equals( fieldNullValues[j] ) ? null : toJavaValue( value );
						break;
				}
			}
			rows.add( row );
		}
		return new QueryResult( fields, rows );
	}

	private static boolean matches(
			Double distance,
			List<ChromaDistanceFilter> distanceFilters,
			double[] distanceFilterValues) throws SQLException {
		if ( distance == null ) {
			return false;
		}
		for ( int i = 0; i < distanceFilterValues.length; i++ ) {
			// Chroma computes distances with 32-bit floats
			final int comparison = Float.compare( distance.floatValue(), (float) distanceFilterValues[i] );
			final boolean matches = switch ( distanceFilters.get( i ).operator() ) {
				case EQ -> comparison == 0;
				case NE -> comparison != 0;
				case GT -> comparison > 0;
				case GTE -> comparison >= 0;
				case LT -> comparison < 0;
				case LTE -> comparison <= 0;
				default -> throw new SQLException(
						"Unsupported distance operator: " + distanceFilters.get( i ).operator().symbol() );
			};
			if ( !matches ) {
				return false;
			}
		}
		return true;
	}

	private static final int METADATA_FIELD = 0;
	private static final int ID_FIELD = 1;
	private static final int DISTANCE_FIELD = 2;
	private static final int DOCUMENT_FIELD = 3;
	private static final int EMBEDDING_FIELD = 4;

	/**
	 * Converts the distance as returned by Chroma to the value of a distance function.
	 */
	private enum DistanceFunction {
		// Chroma returns the squared euclidean distance for the l2 space
		EUCLIDEAN,
		RAW,
		// Chroma returns 1 - inner product for the ip space
		INNER_PRODUCT,
		NEGATIVE_INNER_PRODUCT;

		static DistanceFunction of(String distanceFunction) throws SQLException {
			return switch ( distanceFunction ) {
				case "euclidean_distance" -> EUCLIDEAN;
				case "euclidean_squared_distance", "cosine_distance" -> RAW;
				case "inner_product" -> INNER_PRODUCT;
				case "negative_inner_product" -> NEGATIVE_INNER_PRODUCT;
				default -> throw new SQLException( "Unsupported distance function: " + distanceFunction );
			};
		}

		Double distance(Double rawDistance) {
			if ( rawDistance == null ) {
				return null;
			}
			return switch ( this ) {
				case EUCLIDEAN -> Math.sqrt( rawDistance );
				case RAW -> rawDistance;
				case INNER_PRODUCT -> 1D - rawDistance;
				case NEGATIVE_INNER_PRODUCT -> rawDistance - 1D;
			};
		}
	}

	private static float[] toFloatArray(JsonElement element) {
		if ( !( element instanceof JsonArray array ) ) {
			return null;
		}
		final float[] floats = new float[array.size()];
		for ( int i = 0; i < floats.length; i++ ) {
			floats[i] = array.get( i ).getAsFloat();
		}
		return floats;
	}

	private static Object toJavaValue(JsonElement element) {
		if ( element == null || element.isJsonNull() ) {
			return null;
		}
		else if ( element instanceof JsonPrimitive primitive ) {
			if ( primitive.isString() ) {
				return primitive.getAsString();
			}
			else if ( primitive.isBoolean() ) {
				return primitive.getAsBoolean();
			}
			else {
				final String number = primitive.getAsString();
				for ( int i = 0; i < number.length(); i++ ) {
					final char c = number.charAt( i );
					if ( c == '.' || c == 'e' || c == 'E' ) {
						return primitive.getAsDouble();
					}
				}
				return primitive.getAsLong();
			}
		}
		else if ( element instanceof JsonArray array ) {
			final Object[] values = new Object[array.size()];
			for ( int i = 0; i < values.length; i++ ) {
				values[i] = toJavaValue( array.get( i ) );
			}
			return values;
		}
		else {
			return ChromaJsonHelper.toJson( element );
		}
	}

	// -------------- Parameter resolution

	private static boolean isEmptyString(JsonElement value) {
		return value instanceof JsonPrimitive primitive && primitive.isString() && primitive.getAsString().isEmpty();
	}

	private static boolean isAbsent(JsonElement value) {
		return value == null || value.isJsonNull();
	}

	private static JsonElement idValue(JsonElement value) throws SQLException {
		if ( value instanceof JsonPrimitive primitive ) {
			// Chroma only supports string ids, so the driver takes care of the conversion
			return new JsonPrimitive( primitive.getAsString() );
		}
		throw new SQLException( "Unsupported id value: " + value );
	}

	private JsonArray resolveIds(List<ChromaValue> ids, Object[] parameterValues) throws SQLException {
		if ( ids == null ) {
			return null;
		}
		final JsonArray result = new JsonArray();
		for ( ChromaValue id : ids ) {
			addIds( result, resolve( id, parameterValues ) );
		}
		return result;
	}

	private static void addIds(JsonArray result, JsonElement value) throws SQLException {
		if ( value instanceof JsonArray array ) {
			for ( JsonElement element : array ) {
				addIds( result, element );
			}
		}
		else if ( !isAbsent( value ) ) {
			// A null id can't match anything
			result.add( idValue( value ) );
		}
	}

	/**
	 * Converts the value of a field of a record to JSON. If the value is null,
	 * the value that represents null for the field is used, if the statement has one.
	 */
	private JsonElement resolve(
			String field,
			ChromaValue value,
			AbstractChromaDataStatement definition,
			Object[] parameterValues) throws SQLException {
		final JsonElement result = resolve( value, parameterValues );
		if ( isAbsent( result ) && definition.getNullValues() != null && definition.getNullValues().containsKey( field ) ) {
			return resolve( definition.getNullValues().get( field ), parameterValues );
		}
		return result;
	}

	/**
	 * Converts the value to JSON, replacing parameter markers with the bound values.
	 */
	private JsonElement resolve(ChromaValue value, Object[] parameterValues) throws SQLException {
		if ( value == null || value instanceof ChromaNullValue ) {
			return JsonNull.INSTANCE;
		}
		else if ( value instanceof ChromaParameterValue parameter ) {
			final int index = parameter.index();
			if ( index < 0 || index >= parameterValues.length ) {
				throw new SQLException( "No value bound for parameter with index: " + index );
			}
			return toJson( parameterValues[index] );
		}
		else if ( value instanceof ChromaArrayValue array ) {
			final JsonArray result = new JsonArray( array.elements().size() );
			for ( ChromaValue element : array.elements() ) {
				result.add( resolve( element, parameterValues ) );
			}
			return result;
		}
		else if ( value instanceof ChromaStringValue string ) {
			return new JsonPrimitive( string.value() );
		}
		else if ( value instanceof ChromaNumberValue number ) {
			return new JsonPrimitive( number.value() );
		}
		else {
			return new JsonPrimitive( ( (ChromaBooleanValue) value ).value() );
		}
	}

	private JsonElement resolveWhere(AbstractChromaFilterableStatement definition, Object[] parameterValues) throws SQLException {
		final String where = definition.getWhere();
		if ( where == null ) {
			return null;
		}
		final JsonElement filter;
		try {
			filter = ChromaJsonHelper.parse( where );
		}
		catch (JsonParseException e) {
			throw new SQLException( "Invalid filter: " + where, e );
		}
		return filter.isJsonNull() ? null : resolveFilter( filter, parameterValues );
	}

	/**
	 * Replaces the parameter markers of the filter with the bound values and normalizes the filter,
	 * see {@link AbstractChromaFilterableStatement#getWhere()} for the rules.
	 */
	private JsonElement resolveFilter(JsonElement filter, Object[] parameterValues) throws SQLException {
		if ( !( filter instanceof JsonObject object ) || object.size() != 1 ) {
			throw new SQLException( "Invalid filter: " + filter );
		}
		final String key = object.keySet().iterator().next();
		final JsonElement value = object.get( key );
		if ( key.equals( AND_OPERATOR ) || key.equals( OR_OPERATOR ) ) {
			if ( !( value instanceof JsonArray operands ) ) {
				throw new SQLException( "Invalid filter: " + filter );
			}
			final JsonArray resolvedOperands = new JsonArray();
			for ( JsonElement operand : operands ) {
				final JsonArray elementPredicates = resolveElementPredicates( operand, parameterValues );
				if ( elementPredicates != null ) {
					// One predicate per array element, which this junction combines
					resolvedOperands.addAll( elementPredicates );
				}
				else {
					resolvedOperands.add( resolveFilter( operand, parameterValues ) );
				}
			}
			return junction( key, resolvedOperands );
		}
		final JsonArray elementPredicates = resolveElementPredicates( filter, parameterValues );
		if ( elementPredicates != null ) {
			return junction( AND_OPERATOR, elementPredicates );
		}
		if ( !( value instanceof JsonObject operatorObject ) || isParameterMarker( value ) ) {
			// The short form of an equality comparison
			return resolveComparison( key, "$eq", resolveOperand( value, parameterValues ) );
		}
		if ( operatorObject.size() != 1 ) {
			throw new SQLException( "Invalid filter: " + filter );
		}
		final String operator = operatorObject.keySet().iterator().next();
		return resolveComparison( key, operator, resolveOperand( operatorObject.get( operator ), parameterValues ) );
	}

	/**
	 * Resolves a <code>$contains</code> or <code>$not_contains</code> comparison with an array as operand
	 * to one comparison per array element.
	 *
	 * @return The comparisons, or <code>null</code> if the filter is something else
	 */
	private JsonArray resolveElementPredicates(JsonElement filter, Object[] parameterValues) throws SQLException {
		if ( filter instanceof JsonObject object && object.size() == 1 ) {
			final String key = object.keySet().iterator().next();
			if ( object.get( key ) instanceof JsonObject operatorObject && operatorObject.size() == 1 ) {
				final String operator = operatorObject.keySet().iterator().next();
				if ( ( operator.equals( "$contains" ) || operator.equals( "$not_contains" ) )
						&& resolveOperand( operatorObject.get( operator ), parameterValues ) instanceof JsonArray array ) {
					final JsonArray flattened = new JsonArray();
					flatten( flattened, array );
					if ( flattened.isEmpty() ) {
						throw new SQLException( "Chroma does not support an empty array for the " + operator + " operator" );
					}
					final JsonArray predicates = new JsonArray( flattened.size() );
					for ( JsonElement element : flattened ) {
						predicates.add( predicate( key, operator, element ) );
					}
					return predicates;
				}
			}
		}
		return null;
	}

	private static JsonElement resolveComparison(String key, String operator, JsonElement operand) throws SQLException {
		if ( operator.equals( "$in" ) || operator.equals( "$nin" ) ) {
			final JsonArray flattened = new JsonArray();
			flatten( flattened, operand );
			if ( containsNull( operand ) && ( operator.equals( "$nin" ) || flattened.isEmpty() ) ) {
				// A not in predicate with a null element is never true, since the comparison with null is unknown.
				// For an in predicate, a null element can't match, so only the other elements matter
				return unknownPredicate();
			}
			if ( flattened.isEmpty() ) {
				throw new SQLException( "Chroma does not support an empty list for the " + operator + " operator" );
			}
			return predicate( key, operator, flattened );
		}
		// A comparison with null is never true
		return isAbsent( operand ) ? unknownPredicate() : predicate( key, operator, operand );
	}

	private static boolean isParameterMarker(JsonElement element) {
		return element instanceof JsonObject object && object.size() == 1 && object.has( ChromaJsonHelper.PARAMETER_KEY );
	}

	/**
	 * Replaces the parameter markers within the operand of a filter with the bound values.
	 */
	private JsonElement resolveOperand(JsonElement operand, Object[] parameterValues) throws SQLException {
		if ( operand instanceof JsonArray array ) {
			final JsonArray result = new JsonArray( array.size() );
			for ( JsonElement element : array ) {
				result.add( resolveOperand( element, parameterValues ) );
			}
			return result;
		}
		else if ( operand instanceof JsonObject ) {
			try {
				return resolve( ChromaJsonHelper.parseValue( operand.toString() ), parameterValues );
			}
			catch (JsonParseException e) {
				throw new SQLException( "Invalid filter operand: " + operand, e );
			}
		}
		return operand;
	}

	/**
	 * A predicate that matches no record, since an equality comparison only matches records that have the key.
	 */
	private static JsonObject unknownPredicate() {
		return predicate( ChromaJsonHelper.ABSENT_METADATA_KEY, "$eq", new JsonPrimitive( "" ) );
	}

	private static JsonObject predicate(String key, String operator, JsonElement operand) {
		final JsonObject operatorObject = new JsonObject();
		operatorObject.add( operator, operand );
		final JsonObject predicate = new JsonObject();
		predicate.add( key, operatorObject );
		return predicate;
	}

	private static JsonElement junction(String operator, JsonArray operands) throws SQLException {
		if ( operands.isEmpty() ) {
			throw new SQLException( "Invalid empty " + operator + " filter" );
		}
		else if ( operands.size() == 1 ) {
			// Chroma requires at least two operands
			return operands.get( 0 );
		}
		final JsonObject junction = new JsonObject();
		junction.add( operator, operands );
		return junction;
	}

	private static boolean containsNull(JsonElement element) {
		if ( element instanceof JsonArray array ) {
			for ( JsonElement arrayElement : array ) {
				if ( containsNull( arrayElement ) ) {
					return true;
				}
			}
			return false;
		}
		return isAbsent( element );
	}

	private static void flatten(JsonArray result, JsonElement element) {
		if ( element instanceof JsonArray array ) {
			for ( JsonElement arrayElement : array ) {
				flatten( result, arrayElement );
			}
		}
		else if ( !isAbsent( element ) ) {
			result.add( element );
		}
	}

	private static String isoTimestamp(String timestamp) {
		// Normalize the format "yyyy-MM-dd HH:mm:ss.SSS[XXX]" to an ISO-8601 instant, which is what the result set parses
		final String iso = timestamp.replace( ' ', 'T' );
		final int timeStart = iso.indexOf( 'T' );
		final boolean hasOffset = iso.endsWith( "Z" ) || iso.indexOf( '+', timeStart ) != -1
				|| iso.indexOf( '-', timeStart ) != -1;
		return hasOffset ? iso : iso + "Z";
	}

	private JsonElement toJson(Object parameterValue) throws SQLException {
		if ( parameterValue == null ) {
			return JsonNull.INSTANCE;
		}
		else if ( parameterValue instanceof JsonElement jsonElement ) {
			return jsonElement;
		}
		else if ( parameterValue instanceof String string ) {
			return new JsonPrimitive( string );
		}
		else if ( parameterValue instanceof Number number ) {
			return new JsonPrimitive( number );
		}
		else if ( parameterValue instanceof Boolean bool ) {
			return new JsonPrimitive( bool );
		}
		else if ( parameterValue instanceof Character character ) {
			return new JsonPrimitive( character.toString() );
		}
		else if ( parameterValue instanceof UUID uuid ) {
			return new JsonPrimitive( uuid.toString() );
		}
		else if ( parameterValue instanceof java.util.Date date ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, date, GMT );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof DateWithCalendar dateWithCalendar ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, dateWithCalendar.date(), dateWithCalendar.calendar().getTimeZone() );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof java.util.Calendar calendar ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, calendar, GMT );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof LocalDate date ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, OffsetDateTime.of( date, LocalTime.MIN, ZoneOffset.UTC ), true, GMT );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof LocalTime time ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, OffsetDateTime.of( LocalDate.EPOCH, time, ZoneOffset.UTC ), true, GMT );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof LocalDateTime dateTime ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, OffsetDateTime.of( dateTime, ZoneOffset.UTC ), true, GMT );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof Instant instant ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, instant, true, GMT );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof OffsetDateTime offsetDateTime ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, offsetDateTime, true, GMT );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof ZonedDateTime zonedDateTime ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, zonedDateTime.toInstant(), true, GMT );
			return new JsonPrimitive( isoTimestamp( sb.toString() ) );
		}
		else if ( parameterValue instanceof Array array ) {
			return toJson( array.getArray() );
		}
		else if ( parameterValue instanceof boolean[] booleans ) {
			final JsonArray array = new JsonArray( booleans.length );
			for ( boolean b : booleans ) {
				array.add( new JsonPrimitive( b ) );
			}
			return array;
		}
		else if ( parameterValue instanceof byte[] bytes ) {
			// Chroma has no binary type, so binary data is stored as hex encoded string
			return new JsonPrimitive( PrimitiveByteArrayJavaType.INSTANCE.toString( bytes ) );
		}
		else if ( parameterValue instanceof short[] shorts ) {
			final JsonArray array = new JsonArray( shorts.length );
			for ( short s : shorts ) {
				array.add( new JsonPrimitive( s ) );
			}
			return array;
		}
		else if ( parameterValue instanceof int[] ints ) {
			final JsonArray array = new JsonArray( ints.length );
			for ( int i : ints ) {
				array.add( new JsonPrimitive( i ) );
			}
			return array;
		}
		else if ( parameterValue instanceof long[] longs ) {
			final JsonArray array = new JsonArray( longs.length );
			for ( long l : longs ) {
				array.add( new JsonPrimitive( l ) );
			}
			return array;
		}
		else if ( parameterValue instanceof float[] floats ) {
			final JsonArray array = new JsonArray( floats.length );
			for ( float f : floats ) {
				array.add( new JsonPrimitive( f ) );
			}
			return array;
		}
		else if ( parameterValue instanceof double[] doubles ) {
			final JsonArray array = new JsonArray( doubles.length );
			for ( double d : doubles ) {
				array.add( new JsonPrimitive( d ) );
			}
			return array;
		}
		else if ( parameterValue instanceof char[] chars ) {
			return new JsonPrimitive( new String( chars ) );
		}
		else if ( parameterValue instanceof Object[] objects ) {
			final JsonArray array = new JsonArray( objects.length );
			for ( Object o : objects ) {
				array.add( toJson( o ) );
			}
			return array;
		}
		else if ( parameterValue instanceof Collection<?> collection ) {
			final JsonArray array = new JsonArray( collection.size() );
			for ( Object o : collection ) {
				array.add( toJson( o ) );
			}
			return array;
		}
		else if ( parameterValue instanceof InputStream inputStream ) {
			try {
				return new JsonPrimitive( PrimitiveByteArrayJavaType.INSTANCE.toString( inputStream.readAllBytes() ) );
			}
			catch (IOException e) {
				throw new SQLException( "Couldn't extract bytes to bind parameter value", e );
			}
		}
		else if ( parameterValue instanceof Blob blob ) {
			return new JsonPrimitive( PrimitiveByteArrayJavaType.INSTANCE.toString( blob.getBytes( 1, (int) blob.length() ) ) );
		}
		else if ( parameterValue instanceof Clob clob ) {
			return new JsonPrimitive( clob.getSubString( 1, (int) clob.length() ) );
		}
		else if ( parameterValue instanceof Reader reader ) {
			try {
				final StringBuilder result = new StringBuilder();
				final char[] buffer = new char[8192];
				int readChars;
				while ( (readChars = reader.read( buffer, 0, buffer.length )) != -1 ) {
					result.append( buffer, 0, readChars );
				}
				return new JsonPrimitive( result.toString() );
			}
			catch (IOException e) {
				throw new SQLException( "Couldn't extract characters to bind parameter value", e );
			}
		}
		else {
			throw new SQLException( "Unsupported parameter type: " + parameterValue.getClass().getName() );
		}
	}

	void checkClosed() throws SQLException {
		if ( isClosed() ) {
			throw new SQLException("Already closed");
		}
	}

	@Override
	public Statement createStatement() throws SQLException {
		checkClosed();
		return new ChromaStatement( this );
	}

	@Override
	public PreparedStatement prepareStatement(String sql) throws SQLException {
		checkClosed();
		return new ChromaPreparedStatement( this, sql );
	}

	@Override
	public CallableStatement prepareCall(String sql) throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public Statement createStatement(int resultSetType, int resultSetConcurrency) throws SQLException {
		checkClosed();
		return createStatement();
	}

	@Override
	public PreparedStatement prepareStatement(String sql, int resultSetType, int resultSetConcurrency)
			throws SQLException {
		checkClosed();
		return prepareStatement( sql );
	}

	@Override
	public CallableStatement prepareCall(String sql, int resultSetType, int resultSetConcurrency) throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public Statement createStatement(int resultSetType, int resultSetConcurrency, int resultSetHoldability)
			throws SQLException {
		checkClosed();
		return createStatement();
	}

	@Override
	public PreparedStatement prepareStatement(String sql, int resultSetType, int resultSetConcurrency, int resultSetHoldability)
			throws SQLException {
		checkClosed();
		return prepareStatement( sql );
	}

	@Override
	public CallableStatement prepareCall(String sql, int resultSetType, int resultSetConcurrency, int resultSetHoldability)
			throws SQLException {
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public PreparedStatement prepareStatement(String sql, int autoGeneratedKeys) throws SQLException {
		checkClosed();
		return prepareStatement( sql );
	}

	@Override
	public PreparedStatement prepareStatement(String sql, int[] columnIndexes) throws SQLException {
		checkClosed();
		return prepareStatement( sql );
	}

	@Override
	public PreparedStatement prepareStatement(String sql, String[] columnNames) throws SQLException {
		checkClosed();
		return prepareStatement( sql );
	}

	@Override
	public String nativeSQL(String sql) throws SQLException {
		checkClosed();
		return sql;
	}

	@Override
	public void setAutoCommit(boolean autoCommit) throws SQLException {
		checkClosed();
		// todo (chroma): figure out how to deal with auto-commit
//		if ( !autoCommit ) {
//			throw new SQLException( "Cannot set auto-commit to false" );
//		}
	}

	@Override
	public boolean getAutoCommit() throws SQLException {
		checkClosed();
		return true;
	}

	@Override
	public void commit() throws SQLException {
		checkClosed();
	}

	@Override
	public void rollback() throws SQLException {
		checkClosed();
	}

	@Override
	public void close() {
		closed = true;
	}

	@Override
	public boolean isClosed() {
		return closed;
	}

	@Override
	public DatabaseMetaData getMetaData() throws SQLException {
		checkClosed();
		return new ChromaDatabaseMetaData( this );
	}

	@Override
	public void setReadOnly(boolean readOnly) throws SQLException {
		checkClosed();
	}

	@Override
	public boolean isReadOnly() throws SQLException {
		checkClosed();
		return false;
	}

	@Override
	public void setCatalog(String catalog) throws SQLException {
		checkClosed();
		// todo (chroma): use this to configure database?
	}

	@Override
	public String getCatalog() throws SQLException {
		checkClosed();
		return "";
	}

	@Override
	public void setSchema(String schema) throws SQLException {
		checkClosed();
		// todo (chroma): use this to configure database?
	}

	@Override
	public String getSchema() throws SQLException {
		checkClosed();
		return "";
	}

	@Override
	public void setTransactionIsolation(int level) throws SQLException {
		checkClosed();
	}

	@Override
	public int getTransactionIsolation() throws SQLException {
		checkClosed();
		return Connection.TRANSACTION_NONE;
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
	public Map<String, Class<?>> getTypeMap() throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public void setTypeMap(Map<String, Class<?>> map) throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public void setHoldability(int holdability) throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public int getHoldability() throws SQLException {
		checkClosed();
		return ResultSet.HOLD_CURSORS_OVER_COMMIT;
	}

	@Override
	public Savepoint setSavepoint() throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public Savepoint setSavepoint(String name) throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public void rollback(Savepoint savepoint) throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public void releaseSavepoint(Savepoint savepoint) throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public Clob createClob() throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public Blob createBlob() throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public NClob createNClob() throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public SQLXML createSQLXML() throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public boolean isValid(int timeout) throws SQLException {
		checkClosed();
		return !closed;
	}

	@Override
	public void setClientInfo(String name, String value) throws SQLClientInfoException {
		throw new SQLClientInfoException();
	}

	@Override
	public void setClientInfo(Properties properties) throws SQLClientInfoException {
		throw new SQLClientInfoException();
	}

	@Override
	public String getClientInfo(String name) throws SQLException {
		checkClosed();
		return "";
	}

	@Override
	public Properties getClientInfo() throws SQLException {
		checkClosed();
		return null;
	}

	@Override
	public Array createArrayOf(String typeName, Object[] elements) throws SQLException {
		checkClosed();
		return new ChromaArray( typeName, elements );
	}

	@Override
	public Struct createStruct(String typeName, Object[] attributes) throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public void abort(Executor executor) throws SQLException {
		if ( executor == null ) {
			throw new SQLException("Executor is null");
		}
		if ( isClosed() ) {
			return;
		}
		executor.execute( this::close );
	}

	@Override
	public void setNetworkTimeout(Executor executor, int milliseconds) throws SQLException {
		checkClosed();
		throw new SQLFeatureNotSupportedException();
	}

	@Override
	public int getNetworkTimeout() throws SQLException {
		checkClosed();
		return 0;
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
