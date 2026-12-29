/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.PineconeArrayValue;
import org.hibernate.pinecone.jdbc.PineconeBooleanValue;
import org.hibernate.pinecone.jdbc.PineconeNullValue;
import org.hibernate.pinecone.jdbc.PineconeSparseVector;
import org.hibernate.pinecone.jdbc.PineconeNumberValue;
import org.hibernate.pinecone.jdbc.PineconeOperator;
import org.hibernate.pinecone.jdbc.PineconeParameterValue;
import org.hibernate.pinecone.jdbc.PineconeStringValue;
import org.hibernate.pinecone.jdbc.PineconeValue;
import org.hibernate.pinecone.jdbc.AbstractPineconeAdd;
import org.hibernate.pinecone.jdbc.AbstractPineconeDataStatement;
import org.hibernate.pinecone.jdbc.AbstractPineconeFilterableStatement;
import org.hibernate.pinecone.jdbc.AbstractPineconeQuery;
import org.hibernate.pinecone.jdbc.PineconeCreateIndex;
import org.hibernate.pinecone.jdbc.PineconeDelete;
import org.hibernate.pinecone.jdbc.PineconeDistanceFilter;
import org.hibernate.pinecone.jdbc.PineconeDropIndex;
import org.hibernate.pinecone.jdbc.PineconeGet;
import org.hibernate.pinecone.jdbc.PineconeQuery;
import org.hibernate.pinecone.jdbc.PineconeTruncateIndex;
import org.hibernate.pinecone.jdbc.PineconeUpdate;
import org.hibernate.sql.spi.StringBuilderSqlAppender;
import org.hibernate.type.descriptor.DateTimeUtils;
import org.hibernate.type.descriptor.java.PrimitiveByteArrayJavaType;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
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
import java.util.HashSet;
import java.util.Set;
import java.util.Properties;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import static org.hibernate.pinecone.jdbc.PineconeJsonHelper.DISTANCE_FIELD_PREFIX;
import static org.hibernate.pinecone.jdbc.PineconeJsonHelper.EMBEDDING_KEY;
import static org.hibernate.pinecone.jdbc.PineconeJsonHelper.SPARSE_EMBEDDING_KEY;
import static org.hibernate.pinecone.jdbc.PineconeJsonHelper.ID_KEY;

/**
 * A JDBC connection that talks to the Pinecone REST API through the JDK {@link HttpClient}.
 * The control plane of Pinecone manages the indexes, and every index has its own host for the data requests.
 */
public class PineconeConnection implements Connection {

	/**
	 * The newest API version that the driver was written against. An index is always described with this version,
	 * since only that tells which API an index belongs to.
	 */
	public static final String LATEST_API_VERSION = "2026-10";
	/**
	 * The last API version that creates and describes an index through its dimension and metric rather than a schema.
	 */
	public static final String LEGACY_API_VERSION = "2026-04";
	// The first API version that creates and describes an index through a schema
	private static final String SCHEMA_API_VERSION = "2026-07";

	private static final TimeZone GMT = TimeZone.getTimeZone( "GMT" );
	private static final String AND_OPERATOR = "$and";
	private static final String OR_OPERATOR = "$or";
	private static final String NOT_OPERATOR = "$not";
	// The key of a filter that matches no record
	private static final String UNKNOWN_KEY = "#unknown";
	// The largest integer up to which a 64-bit floating point number represents every integer
	private static final double MAX_SAFE_INTEGER = 9007199254740992D;
	private static final long INDEX_READY_TIMEOUT_MILLIS = 5 * 60 * 1000;
	private static final long INDEX_READY_POLL_MILLIS = 500;
	private static final long DELETED_INDEX_HOST_TIMEOUT_MILLIS = 2000;
	private static final long DELETED_INDEX_HOST_POLL_MILLIS = 10;

	final HttpClient client;
	final String url;
	final String userName;
	final String apiVersion;
	final String namespace;
	final String cloud;
	final String region;
	// Whether a delete by filter is a single request, rather than a selection of the records that are then deleted by id
	final boolean nativeDeleteByFilter;
	private final String controlUrl;
	private final String apiKey;
	private final boolean secure;
	private final boolean documentsApi;
	private final boolean indexCache;
	// The indexes by name, empty if they are not cached
	private final Map<String, IndexInfo> indexes;
	private final PineconeProtocol protocol;
	private volatile boolean closed;

	public PineconeConnection(
			HttpClient client,
			String url,
			String controlUrl,
			boolean secure,
			String apiKey,
			boolean documentsApi,
			String apiVersion,
			String namespace,
			String cloud,
			String region,
			boolean indexCache,
			boolean nativeDeleteByFilter) throws SQLException {
		this.client = client;
		this.url = url;
		this.userName = "";
		this.controlUrl = controlUrl;
		this.secure = secure;
		this.apiKey = apiKey;
		this.documentsApi = documentsApi;
		this.apiVersion = apiVersion;
		this.namespace = namespace;
		this.cloud = cloud;
		this.region = region;
		this.indexCache = indexCache;
		this.nativeDeleteByFilter = nativeDeleteByFilter;
		this.indexes = indexCache
				? INDEXES.computeIfAbsent( controlUrl, k -> new ConcurrentHashMap<>() )
				: Map.of();
		this.protocol = documentsApi ? new PineconeDocumentsProtocol( this ) : new PineconeVectorsProtocol( this );
	}

	// The indexes, which the record operations require the host of, by control plane URL and index name.
	// They are shared by all connections to a control plane, since describing an index requires a request
	private static final Map<String, Map<String, IndexInfo>> INDEXES = new ConcurrentHashMap<>();

	static String encode(String value) {
		return URLEncoder.encode( value, StandardCharsets.UTF_8 ).replace( "+", "%20" );
	}

	/**
	 * Whether the API version creates and describes an index through its dimension and metric rather than a schema.
	 */
	boolean usesLegacyIndexDescription() {
		return apiVersion.compareTo( SCHEMA_API_VERSION ) < 0;
	}

	/**
	 * The request that creates a serverless index with the given schema fields, as of the API version 2026-07.
	 */
	JsonObject schemaIndex(String indexName, JsonObject fields) {
		final JsonObject deployment = new JsonObject();
		deployment.addProperty( "deployment_type", "managed" );
		deployment.addProperty( "cloud", cloud );
		deployment.addProperty( "region", region );
		final JsonObject schema = new JsonObject();
		schema.add( "fields", fields );
		final JsonObject body = new JsonObject();
		body.addProperty( "name", indexName );
		body.add( "deployment", deployment );
		body.add( "schema", schema );
		return body;
	}

	// -------------- HTTP

	static class PineconeHttpException extends SQLException {
		final int statusCode;

		PineconeHttpException(int statusCode, String message) {
			super( message );
			this.statusCode = statusCode;
		}
	}

	private JsonElement send(String method, String requestUrl, JsonElement body, String version) throws SQLException {
		checkClosed();
		final HttpRequest.Builder builder = HttpRequest.newBuilder( URI.create( requestUrl ) )
				.header( "Accept", "application/json" )
				.header( "X-Pinecone-Api-Version", version );
		if ( apiKey != null && !apiKey.isEmpty() ) {
			builder.header( "Api-Key", apiKey );
		}
		if ( body == null ) {
			builder.method( method, HttpRequest.BodyPublishers.noBody() );
		}
		else {
			builder.header( "Content-Type", "application/json" );
			builder.method( method, HttpRequest.BodyPublishers.ofString( PineconeJsonHelper.toJson( body ) ) );
		}
		final HttpResponse<String> response;
		try {
			response = client.send( builder.build(), HttpResponse.BodyHandlers.ofString( StandardCharsets.UTF_8 ) );
		}
		catch (IOException e) {
			throw new SQLException( "Pinecone request failed: " + method + " " + requestUrl, e );
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SQLException( "Pinecone request was interrupted: " + method + " " + requestUrl, e );
		}
		final String responseBody = response.body();
		if ( response.statusCode() >= 400 ) {
			throw new PineconeHttpException( response.statusCode(), errorMessage( response.statusCode(), responseBody ) );
		}
		if ( responseBody == null || responseBody.isBlank() ) {
			return JsonNull.INSTANCE;
		}
		try {
			return PineconeJsonHelper.parse( responseBody );
		}
		catch (JsonParseException e) {
			throw new SQLException( "Pinecone returned an invalid response: " + responseBody, e );
		}
	}

	private static String errorMessage(int statusCode, String responseBody) {
		String message = responseBody;
		try {
			if ( PineconeJsonHelper.parse( responseBody ) instanceof JsonObject object ) {
				// The control plane nests the message, whereas the data plane does not
				final JsonObject error = object.get( "error" ) instanceof JsonObject nested ? nested : object;
				if ( error.get( "message" ) instanceof JsonPrimitive errorMessage ) {
					message = errorMessage.getAsString();
					if ( error.get( "code" ) instanceof JsonPrimitive code && code.isString() ) {
						message = code.getAsString() + ( message.isEmpty() ? "" : ": " + message );
					}
				}
			}
		}
		catch (RuntimeException e) {
			// Use the raw response body
		}
		return "Pinecone request failed with status " + statusCode + ": " + message;
	}

	JsonElement controlRequest(String method, String path, JsonElement body, String version) throws SQLException {
		return send( method, controlUrl + path, body, version );
	}

	JsonElement dataRequest(IndexInfo index, String method, String path, JsonElement body) throws SQLException {
		return send( method, index.url() + path, body, apiVersion );
	}

	// -------------- Indexes

	/**
	 * What the driver needs to know about an index.
	 *
	 * @param name The name of the index
	 * @param url The URL of the host that serves the data requests of the index
	 * @param dimension The number of dimensions of the dense vector of the index
	 * @param metric The metric of the index: <code>cosine</code>, <code>euclidean</code> or <code>dotproduct</code>
	 * @param ready Whether the index can serve requests
	 * @param vectorField The name of the dense vector field of a document index, if it has one
	 * @param sparseField The name of the sparse vector field of a document index, if it has one
	 * @param dataFields The names of the fields of the schema of a document index, which are not metadata
	 */
	record IndexInfo(
			String name,
			String url,
			int dimension,
			String metric,
			boolean ready,
			String vectorField,
			String sparseField,
			Set<String> dataFields) {
	}

	/**
	 * Returns the index, which is described by the control plane if it is not known yet.
	 */
	private IndexInfo index(String indexName) throws SQLException {
		final IndexInfo index = indexes.get( indexName );
		return index != null ? index : describeIndex( indexName );
	}

	private IndexInfo describeIndex(String indexName) throws SQLException {
		// Describe the index with the latest API version, which Pinecone Local ignores
		final JsonObject json = controlRequest( "GET", "/indexes/" + encode( indexName ), null, LATEST_API_VERSION )
				.getAsJsonObject();
		final IndexInfo index = toIndexInfo( indexName, json );
		if ( indexCache && index.ready() ) {
			indexes.put( indexName, index );
		}
		return index;
	}

	private IndexInfo toIndexInfo(String indexName, JsonObject json) throws SQLException {
		int dimension = 0;
		String metric = null;
		// Whether the index is a document index, which only the Documents API can access
		boolean documentIndex = false;
		String vectorField = null;
		String sparseField = null;
		final Set<String> dataFields = new HashSet<>();
		if ( json.get( "schema" ) instanceof JsonObject schema && schema.get( "fields" ) instanceof JsonObject fields ) {
			// A vector index describes its vectors through reserved names
			documentIndex = !fields.has( "_values" ) && !fields.has( "_sparse_values" );
			for ( Map.Entry<String, JsonElement> entry : fields.entrySet() ) {
				if ( !( entry.getValue() instanceof JsonObject field ) ) {
					continue;
				}
				final String type = field.get( "type" ) instanceof JsonPrimitive typeValue ? typeValue.getAsString() : "";
				if ( "dense_vector".equals( type ) ) {
					vectorField = entry.getKey();
					dimension = field.get( "dimension" ).getAsInt();
					metric = field.get( "metric" ).getAsString();
				}
				else if ( "sparse_vector".equals( type ) ) {
					sparseField = entry.getKey();
				}
				// A metadata field that is configured for filtering is also described, and only tells that it is filterable
				if ( !field.has( "filterable" ) ) {
					dataFields.add( entry.getKey() );
				}
			}
		}
		else {
			// The description of an API version before 2026-07, which is also what Pinecone Local returns
			if ( json.get( "dimension" ) instanceof JsonPrimitive dimensionValue ) {
				dimension = dimensionValue.getAsInt();
			}
			if ( json.get( "metric" ) instanceof JsonPrimitive metricValue ) {
				metric = metricValue.getAsString();
			}
		}
		if ( documentIndex != documentsApi ) {
			throw new SQLException( "The index [" + indexName + "] is a " + ( documentIndex ? "document" : "vector" )
					+ " index, which requires the URL parameter api=" + ( documentIndex ? "documents" : "vectors" ) );
		}
		final String host = json.get( "host" ).getAsString();
		final boolean ready = json.get( "status" ) instanceof JsonObject status
				&& status.get( "ready" ) instanceof JsonPrimitive readyValue
				&& readyValue.getAsBoolean();
		return new IndexInfo(
				indexName,
				host.contains( "://" ) ? host : ( secure ? "https://" : "http://" ) + host,
				dimension,
				metric,
				ready,
				documentIndex ? vectorField : null,
				documentIndex ? sparseField : null,
				documentIndex ? Set.copyOf( dataFields ) : Set.of()
		);
	}

	String serverVersion() {
		return apiVersion;
	}

	List<String> indexNames() throws SQLException {
		final List<String> names = new ArrayList<>();
		final JsonObject response = controlRequest( "GET", "/indexes", null, LATEST_API_VERSION ).getAsJsonObject();
		if ( response.get( "indexes" ) instanceof JsonArray indexArray ) {
			for ( JsonElement index : indexArray ) {
				names.add( index.getAsJsonObject().get( "name" ).getAsString() );
			}
		}
		return names;
	}

	// -------------- Schema operations

	void createIndex(PineconeCreateIndex definition) throws SQLException {
		protocol.createIndex( definition );
		// An index is created asynchronously
		final long timeout = System.currentTimeMillis() + INDEX_READY_TIMEOUT_MILLIS;
		while ( !describeIndex( definition.getIndex() ).ready() ) {
			if ( System.currentTimeMillis() > timeout ) {
				throw new SQLException( "The index [" + definition.getIndex() + "] did not become ready in time" );
			}
			sleep( INDEX_READY_POLL_MILLIS, definition.getIndex() );
		}
	}

	void dropIndex(PineconeDropIndex definition) throws SQLException {
		final String indexName = definition.getIndex();
		if ( indexCache ) {
			indexes.remove( indexName );
		}
		final String path = "/indexes/" + encode( indexName );
		final String dataUrl;
		try {
			final String host = controlRequest( "GET", path, null, LATEST_API_VERSION ).getAsJsonObject()
					.get( "host" ).getAsString();
			dataUrl = host.contains( "://" ) ? host : ( secure ? "https://" : "http://" ) + host;
			controlRequest( "DELETE", path, null, LATEST_API_VERSION );
		}
		catch (PineconeHttpException e) {
			if ( e.statusCode != 404 ) {
				throw e;
			}
			// Dropping an index that does not exist is not an error
			return;
		}
		// An index is deleted asynchronously, and its name can only be used again once it is gone
		final long timeout = System.currentTimeMillis() + INDEX_READY_TIMEOUT_MILLIS;
		while ( true ) {
			try {
				controlRequest( "GET", path, null, LATEST_API_VERSION );
			}
			catch (PineconeHttpException e) {
				if ( e.statusCode == 404 ) {
					break;
				}
				throw e;
			}
			if ( System.currentTimeMillis() > timeout ) {
				throw new SQLException( "The index [" + indexName + "] was not deleted in time" );
			}
			sleep( INDEX_READY_POLL_MILLIS, indexName );
		}
		// Pinecone Local keeps serving a deleted index for a moment, but already assigns its port to the next index
		// that is created. Requests to that index would then reach the deleted index, so wait for it to stop.
		// The wait is short, since the host of a deleted index of the Pinecone service is never assigned again
		final long hostTimeout = System.currentTimeMillis() + DELETED_INDEX_HOST_TIMEOUT_MILLIS;
		while ( System.currentTimeMillis() < hostTimeout ) {
			try {
				send( "POST", dataUrl + "/describe_index_stats", new JsonObject(), apiVersion );
			}
			catch (SQLException e) {
				break;
			}
			sleep( DELETED_INDEX_HOST_POLL_MILLIS, indexName );
		}
	}

	private static void sleep(long millis, String indexName) throws SQLException {
		try {
			Thread.sleep( millis );
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SQLException( "Interrupted while waiting for the index [" + indexName + "]", e );
		}
	}

	int truncateIndex(PineconeTruncateIndex definition) throws SQLException {
		final IndexInfo index = index( definition.getIndex() );
		final long count = protocol.count( index, null, null );
		protocol.truncate( index );
		return (int) Math.min( count, Integer.MAX_VALUE );
	}

	// -------------- Data manipulation

	int executeAdd(AbstractPineconeAdd definition, List<Object[]> parameterValueSets) throws SQLException {
		final List<PineconeRecord> records = new ArrayList<>();
		for ( Object[] parameterValues : parameterValueSets ) {
			for ( Map<String, PineconeValue> record : definition.getRecords() ) {
				final PineconeRecord pineconeRecord = toRecord( definition, record, parameterValues, false );
				if ( pineconeRecord.id == null ) {
					throw new SQLException( "No value for [" + ID_KEY
							+ "] in a record of the index [" + definition.getIndex() + "] given" );
				}
				// A document index need not have a dense vector field
				if ( !documentsApi && ( pineconeRecord.values == null || pineconeRecord.values.isJsonNull() ) ) {
					throw new SQLException( "No value for [" + EMBEDDING_KEY + "] in a record of the index ["
							+ definition.getIndex() + "] given, but Pinecone requires a vector for every record" );
				}
				records.add( pineconeRecord );
			}
		}
		// Pinecone replaces a record that has the same id, so an insert can't detect an existing record
		protocol.upsert( index( definition.getIndex() ), records );
		return records.size();
	}

	/**
	 * Converts the record of a statement, in which the metadata retains a JSON null for a null value
	 * if that is needed to remove the metadata key.
	 */
	private PineconeRecord toRecord(
			AbstractPineconeDataStatement definition,
			Map<String, PineconeValue> record,
			Object[] parameterValues,
			boolean retainNulls) throws SQLException {
		String id = null;
		JsonElement values = null;
		JsonElement sparseValues = null;
		JsonObject metadata = null;
		for ( Map.Entry<String, PineconeValue> entry : record.entrySet() ) {
			final String column = entry.getKey();
			final JsonElement value = resolve( entry.getValue(), parameterValues );
			if ( column.equals( ID_KEY ) ) {
				id = idValue( value ).getAsString();
			}
			else if ( column.equals( EMBEDDING_KEY ) ) {
				values = value;
			}
			else if ( column.equals( SPARSE_EMBEDDING_KEY ) ) {
				if ( !documentsApi && !isAbsent( value ) ) {
					throw new SQLFeatureNotSupportedException( "The driver only supports sparse vectors with the "
							+ "Documents API of Pinecone, which the URL parameter api=documents selects" );
				}
				sparseValues = value;
			}
			else {
				// Pinecone has no null metadata values, so null is represented through the absence of the key
				final boolean present = !isAbsent( value );
				if ( present || retainNulls ) {
					if ( metadata == null ) {
						metadata = new JsonObject();
					}
					metadata.add( column, present ? metadataValue( column, value ) : JsonNull.INSTANCE );
				}
			}
		}
		final PineconeRecord pineconeRecord = new PineconeRecord( id, values, metadata );
		pineconeRecord.sparseValues = sparseValues;
		return pineconeRecord;
	}

	/**
	 * Converts a value to what Pinecone can store as metadata, which is a string, a number, a boolean
	 * or a list of strings. The elements of a list of something else are stored as strings.
	 */
	private static JsonElement metadataValue(String column, JsonElement value) throws SQLException {
		if ( value instanceof JsonArray array ) {
			final JsonArray strings = new JsonArray( array.size() );
			for ( JsonElement element : array ) {
				if ( !( element instanceof JsonPrimitive primitive ) ) {
					throw new SQLException( "Unsupported element [" + element + "] in the array for [" + column
							+ "]. Pinecone only supports arrays without null elements and nested arrays" );
				}
				strings.add( elementString( primitive ) );
			}
			return strings;
		}
		else if ( value instanceof JsonPrimitive ) {
			return value;
		}
		throw new SQLException( "Unsupported value [" + value + "] for [" + column + "]" );
	}

	/**
	 * The string that an element of an array is stored as, which is the same for numbers that are equal.
	 */
	private static String elementString(JsonPrimitive element) {
		if ( element.isNumber() ) {
			try {
				final BigDecimal number = new BigDecimal( element.getAsString() );
				return number.signum() == 0 ? "0" : number.stripTrailingZeros().toPlainString();
			}
			catch (NumberFormatException e) {
				// E.g. NaN
			}
		}
		return element.getAsString();
	}

	int executeUpdate(PineconeUpdate definition, Object[] parameterValues) throws SQLException {
		final IndexInfo index = index( definition.getIndex() );
		int updated = 0;
		for ( Map<String, PineconeValue> record : definition.getRecords() ) {
			final PineconeRecord changes = toRecord( definition, record, parameterValues, true );
			if ( changes.values != null && changes.values.isJsonNull() ) {
				throw new SQLException( "The [" + EMBEDDING_KEY + "] of a record of the index ["
						+ definition.getIndex() + "] can't be set to null, since Pinecone requires a vector for every record" );
			}
			final List<String> ids;
			final JsonElement where;
			if ( changes.id != null ) {
				ids = List.of( changes.id );
				where = null;
			}
			else {
				ids = resolveIds( definition.getIds(), parameterValues );
				where = resolveWhere( definition, parameterValues );
			}
			if ( ids == null || !ids.isEmpty() ) {
				updated += protocol.update( index, changes, ids, where );
			}
		}
		return updated;
	}

	int executeDelete(PineconeDelete definition, Object[] parameterValues) throws SQLException {
		final List<String> ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		if ( ids != null && ids.isEmpty() ) {
			return 0;
		}
		return protocol.delete( index( definition.getIndex() ), ids, where );
	}

	// -------------- Queries

	/**
	 * The result of a query, with one value per field for every row.
	 */
	record QueryResult(List<String> fields, List<Object[]> rows) {
	}

	QueryResult executeGet(PineconeGet definition, Object[] parameterValues) throws SQLException {
		final List<String> ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		if ( definition.isCount() ) {
			final long count = ids != null && ids.isEmpty()
					? 0
					: protocol.count( index( definition.getIndex() ), ids, where );
			return new QueryResult( countFields( definition ), List.<Object[]>of( new Object[] { count } ) );
		}
		if ( ids != null && ids.isEmpty() ) {
			return new QueryResult( definition.getFields() == null ? List.of() : definition.fieldLabels(), List.of() );
		}
		final List<PineconeRecord> records = protocol.find(
				index( definition.getIndex() ),
				ids,
				where,
				includesValues( definition ),
				includesMetadata( definition )
		);
		// Pinecone can neither skip nor limit the records of a filter
		return toResult(
				definition,
				records,
				definition.getOffset() == null ? 0 : definition.getOffset(),
				definition.getLimit(),
				parameterValues
		);
	}

	QueryResult executeQuery(PineconeQuery definition, Object[] parameterValues) throws SQLException {
		final List<String> ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		final JsonElement queryEmbedding = resolve( definition.getQueryEmbedding(), parameterValues );
		// An object is a sparse vector
		if ( !queryEmbedding.isJsonArray() && !queryEmbedding.isJsonObject() ) {
			throw new SQLException( "A nearest neighbor search requires a query vector" );
		}
		if ( ids != null && ids.isEmpty() ) {
			return new QueryResult( definition.getFields() == null ? List.of() : definition.fieldLabels(), List.of() );
		}
		final long offset = definition.getOffset() == null ? 0 : definition.getOffset();
		boolean prefixFilter = true;
		if ( definition.getDistanceFilters() != null ) {
			for ( PineconeDistanceFilter distanceFilter : definition.getDistanceFilters() ) {
				prefixFilter = prefixFilter && isPrefixFilter( definition.getDistanceFunction(), distanceFilter.operator() );
			}
		}
		// Pinecone has no offset, and a distance filter that doesn't only cut off the far end of the result
		// has to be applied on all records
		final Long resultCount = definition.getLimit() != null && prefixFilter
				? Long.valueOf( definition.getLimit() + offset )
				: null;
		final List<PineconeRecord> records = protocol.search(
				index( definition.getIndex() ),
				queryEmbedding,
				ids,
				where,
				resultCount,
				includesValues( definition ),
				includesMetadata( definition )
		);
		return toResult( definition, records, offset, definition.getLimit(), parameterValues );
	}

	private static boolean isPrefixFilter(String distanceFunction, PineconeOperator operator) {
		// Pinecone returns records ordered from the most to the least similar, so a filter that only cuts off
		// the far end of the result can safely be applied on the nearest N records
		return "inner_product".equals( distanceFunction )
				? operator == PineconeOperator.GT || operator == PineconeOperator.GTE
				: operator == PineconeOperator.LT || operator == PineconeOperator.LTE;
	}

	private static List<String> countFields(AbstractPineconeQuery definition) {
		return definition.getFields() == null || definition.getFields().isEmpty()
				? List.of( "count" )
				: definition.fieldLabels();
	}

	private static boolean includesValues(AbstractPineconeQuery definition) {
		final List<String> fields = definition.fieldNames();
		return fields == null || fields.contains( EMBEDDING_KEY ) || fields.contains( SPARSE_EMBEDDING_KEY );
	}

	private static boolean includesMetadata(AbstractPineconeQuery definition) {
		final List<String> fields = definition.fieldNames();
		if ( fields == null ) {
			return true;
		}
		for ( String field : fields ) {
			if ( !field.equals( ID_KEY ) && !field.equals( EMBEDDING_KEY ) && !field.equals( SPARSE_EMBEDDING_KEY )
					&& !field.startsWith( DISTANCE_FIELD_PREFIX ) ) {
				return true;
			}
		}
		return false;
	}

	private QueryResult toResult(
			AbstractPineconeQuery definition,
			List<PineconeRecord> records,
			long offset,
			Long limit,
			Object[] parameterValues) throws SQLException {
		// The fields, and the labels of the columns that they produce
		final List<String> fields;
		final List<String> labels;
		if ( definition.getFields() != null ) {
			fields = definition.fieldNames();
			labels = definition.fieldLabels();
		}
		else {
			// Without fields, expose everything that was returned
			final TreeSet<String> metadataKeys = new TreeSet<>();
			for ( PineconeRecord record : records ) {
				if ( record.metadata != null ) {
					metadataKeys.addAll( record.metadata.keySet() );
				}
			}
			fields = new ArrayList<>( metadataKeys.size() + 2 );
			fields.add( ID_KEY );
			fields.addAll( metadataKeys );
			fields.add( EMBEDDING_KEY );
			for ( PineconeRecord record : records ) {
				if ( record.sparseValues != null ) {
					fields.add( SPARSE_EMBEDDING_KEY );
					break;
				}
			}
			labels = fields;
		}
		// Determine what every field refers to upfront, to avoid comparing names for every row
		final int fieldCount = fields.size();
		final int[] fieldKinds = new int[fieldCount];
		final DistanceFunction[] fieldDistanceFunctions = new DistanceFunction[fieldCount];
		for ( int j = 0; j < fieldCount; j++ ) {
			final String field = fields.get( j );
			if ( field.equals( ID_KEY ) ) {
				fieldKinds[j] = ID_FIELD;
			}
			else if ( field.startsWith( DISTANCE_FIELD_PREFIX ) ) {
				fieldKinds[j] = DISTANCE_FIELD;
				fieldDistanceFunctions[j] = DistanceFunction.of( field.substring( DISTANCE_FIELD_PREFIX.length() ) );
			}
			else if ( field.equals( EMBEDDING_KEY ) ) {
				fieldKinds[j] = EMBEDDING_FIELD;
			}
			else if ( field.equals( SPARSE_EMBEDDING_KEY ) ) {
				fieldKinds[j] = SPARSE_EMBEDDING_FIELD;
			}
			else {
				fieldKinds[j] = METADATA_FIELD;
			}
		}
		final PineconeQuery search = definition instanceof PineconeQuery query ? query : null;
		final List<PineconeDistanceFilter> distanceFilters = search == null ? null : search.getDistanceFilters();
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
		final List<Object[]> rows = new ArrayList<>( records.size() );
		long skipped = 0;
		for ( PineconeRecord record : records ) {
			if ( distanceFilters != null && !matches(
					filterDistanceFunction.distance( record.score ),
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
			final Object[] row = new Object[fieldCount];
			for ( int j = 0; j < fieldCount; j++ ) {
				switch ( fieldKinds[j] ) {
					case ID_FIELD:
						row[j] = record.id;
						break;
					case DISTANCE_FIELD:
						row[j] = fieldDistanceFunctions[j].distance( record.score );
						break;
					case EMBEDDING_FIELD:
						row[j] = record.values == null ? null : toFloatArray( record.values );
						break;
					case SPARSE_EMBEDDING_FIELD:
						row[j] = toSparseVector( record.sparseValues );
						break;
					default:
						row[j] = record.metadata == null ? null : toJavaValue( record.metadata.get( fields.get( j ) ) );
						break;
				}
			}
			rows.add( row );
		}
		return new QueryResult( labels, rows );
	}

	private static boolean matches(
			Double distance,
			List<PineconeDistanceFilter> distanceFilters,
			double[] distanceFilterValues) throws SQLException {
		if ( distance == null ) {
			return false;
		}
		for ( int i = 0; i < distanceFilterValues.length; i++ ) {
			// Pinecone computes distances with 32-bit floats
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
	private static final int EMBEDDING_FIELD = 3;
	private static final int SPARSE_EMBEDDING_FIELD = 4;

	/**
	 * Converts the score that Pinecone returns for a record of a vector search to the value of a distance function.
	 */
	private enum DistanceFunction {
		// Pinecone returns the cosine similarity for the cosine metric
		COSINE,
		// Pinecone returns the squared euclidean distance for the euclidean metric
		EUCLIDEAN,
		EUCLIDEAN_SQUARED,
		// Pinecone returns the inner product for the dotproduct metric
		INNER_PRODUCT,
		NEGATIVE_INNER_PRODUCT;

		static DistanceFunction of(String distanceFunction) throws SQLException {
			return switch ( distanceFunction ) {
				case "cosine_distance" -> COSINE;
				case "euclidean_distance" -> EUCLIDEAN;
				case "euclidean_squared_distance" -> EUCLIDEAN_SQUARED;
				case "inner_product" -> INNER_PRODUCT;
				case "negative_inner_product" -> NEGATIVE_INNER_PRODUCT;
				default -> throw new SQLException( "Unsupported distance function: " + distanceFunction );
			};
		}

		Double distance(Double score) {
			if ( score == null ) {
				return null;
			}
			return switch ( this ) {
				case COSINE -> 1D - score;
				case EUCLIDEAN -> Math.sqrt( score );
				case EUCLIDEAN_SQUARED, INNER_PRODUCT -> score;
				case NEGATIVE_INNER_PRODUCT -> -score;
			};
		}
	}

	private static PineconeSparseVector toSparseVector(JsonElement element) {
		if ( !( element instanceof JsonObject object )
				|| !( object.get( "indices" ) instanceof JsonArray indices )
				|| !( object.get( "values" ) instanceof JsonArray values ) ) {
			return null;
		}
		final int[] sparseIndices = new int[indices.size()];
		final float[] sparseValues = new float[values.size()];
		for ( int i = 0; i < sparseIndices.length; i++ ) {
			sparseIndices[i] = indices.get( i ).getAsInt();
			sparseValues[i] = values.get( i ).getAsFloat();
		}
		return new PineconeSparseVector( sparseIndices, sparseValues );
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
				// Pinecone stores every number as 64-bit floating point number, and need not return
				// an integral number with a fraction or a non-integral number with one
				final double number = primitive.getAsDouble();
				if ( number == Math.rint( number ) && Math.abs( number ) <= MAX_SAFE_INTEGER ) {
					final String string = primitive.getAsString();
					if ( string.indexOf( '.' ) == -1 && string.indexOf( 'e' ) == -1 && string.indexOf( 'E' ) == -1 ) {
						return (long) number;
					}
				}
				return number;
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
			return PineconeJsonHelper.toJson( element );
		}
	}

	// -------------- Parameter resolution

	private static boolean isAbsent(JsonElement value) {
		return value == null || value.isJsonNull();
	}

	private static JsonElement idValue(JsonElement value) throws SQLException {
		if ( value instanceof JsonPrimitive primitive ) {
			// Pinecone only supports string ids, so the driver takes care of the conversion
			return new JsonPrimitive( primitive.getAsString() );
		}
		throw new SQLException( "Unsupported id value: " + value );
	}

	private List<String> resolveIds(List<PineconeValue> ids, Object[] parameterValues) throws SQLException {
		if ( ids == null ) {
			return null;
		}
		final List<String> result = new ArrayList<>();
		for ( PineconeValue id : ids ) {
			addIds( result, resolve( id, parameterValues ) );
		}
		return result;
	}

	private static void addIds(List<String> result, JsonElement value) throws SQLException {
		if ( value instanceof JsonArray array ) {
			for ( JsonElement element : array ) {
				addIds( result, element );
			}
		}
		else if ( !isAbsent( value ) ) {
			// A null id can't match anything
			result.add( idValue( value ).getAsString() );
		}
	}

	/**
	 * Converts the value to JSON, replacing parameter markers with the bound values.
	 */
	private JsonElement resolve(PineconeValue value, Object[] parameterValues) throws SQLException {
		if ( value == null || value instanceof PineconeNullValue ) {
			return JsonNull.INSTANCE;
		}
		else if ( value instanceof PineconeParameterValue parameter ) {
			final int index = parameter.index();
			if ( index < 0 || index >= parameterValues.length ) {
				throw new SQLException( "No value bound for parameter with index: " + index );
			}
			return toJson( parameterValues[index] );
		}
		else if ( value instanceof PineconeArrayValue array ) {
			final JsonArray result = new JsonArray( array.elements().size() );
			for ( PineconeValue element : array.elements() ) {
				result.add( resolve( element, parameterValues ) );
			}
			return result;
		}
		else if ( value instanceof PineconeStringValue string ) {
			return new JsonPrimitive( string.value() );
		}
		else if ( value instanceof PineconeNumberValue number ) {
			return new JsonPrimitive( number.value() );
		}
		else {
			return new JsonPrimitive( ( (PineconeBooleanValue) value ).value() );
		}
	}

	private JsonElement resolveWhere(AbstractPineconeFilterableStatement definition, Object[] parameterValues) throws SQLException {
		final String where = definition.getWhere();
		if ( where == null ) {
			return null;
		}
		final JsonElement filter;
		try {
			filter = PineconeJsonHelper.parse( where );
		}
		catch (JsonParseException e) {
			throw new SQLException( "Invalid filter: " + where, e );
		}
		return filter.isJsonNull() ? null : resolveFilter( filter, parameterValues );
	}

	/**
	 * Replaces the parameter markers of the filter with the bound values and normalizes the filter,
	 * see {@link AbstractPineconeFilterableStatement#getWhere()} for the rules.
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
		if ( key.equals( NOT_OPERATOR ) ) {
			if ( !documentsApi ) {
				throw new SQLFeatureNotSupportedException( "The " + NOT_OPERATOR + " operator requires the Documents API "
						+ "of Pinecone, which the URL parameter api=documents selects" );
			}
			final JsonObject negation = new JsonObject();
			negation.add( NOT_OPERATOR, resolveFilter( value, parameterValues ) );
			return negation;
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
		if ( isTextMatchOperator( operator ) && !documentsApi ) {
			throw new SQLFeatureNotSupportedException( "The " + operator + " operator requires the Documents API "
					+ "of Pinecone, which the URL parameter api=documents selects" );
		}
		return resolveComparison( key, operator, resolveOperand( operatorObject.get( operator ), parameterValues ) );
	}

	static boolean isTextMatchOperator(String operator) {
		return operator.equals( "$match_phrase" ) || operator.equals( "$match_all" ) || operator.equals( "$match_any" );
	}

	/**
	 * Whether the filter uses a text-match operator, which Pinecone only supports for retrieving documents.
	 */
	static boolean usesTextMatch(JsonElement filter) {
		if ( filter instanceof JsonObject object ) {
			for ( Map.Entry<String, JsonElement> entry : object.entrySet() ) {
				if ( isTextMatchOperator( entry.getKey() ) || usesTextMatch( entry.getValue() ) ) {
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
						throw new SQLException( "Pinecone does not support an empty array for the " + operator + " operator" );
					}
					final JsonArray predicates = new JsonArray( flattened.size() );
					for ( JsonElement element : flattened ) {
						predicates.add( resolveComparison( key, operator, element ) );
					}
					return predicates;
				}
			}
		}
		return null;
	}

	private static JsonElement resolveComparison(String key, String operator, JsonElement operand) throws SQLException {
		if ( operator.equals( "$contains" ) || operator.equals( "$not_contains" ) ) {
			// A comparison with a list matches if any element of the list matches, and a negated comparison
			// if no element matches. The elements of a list are stored as strings
			if ( !( operand instanceof JsonPrimitive element ) ) {
				// A list has no null elements
				return unknownPredicate();
			}
			return predicate( key, operator.equals( "$contains" ) ? "$eq" : "$ne", new JsonPrimitive( elementString( element ) ) );
		}
		if ( isTextMatchOperator( operator ) ) {
			if ( isAbsent( operand ) ) {
				return unknownPredicate();
			}
			if ( !( operand instanceof JsonPrimitive text ) || !text.isString() ) {
				throw new SQLException( "The " + operator + " operator requires a text, but got: " + operand );
			}
			return predicate( key, operator, operand );
		}
		if ( operator.equals( "$exists" ) ) {
			// The operand tells whether the key must exist, and is null if the predicate does not apply
			return operand instanceof JsonPrimitive ? predicate( key, operator, operand ) : unknownPredicate();
		}
		if ( operator.equals( "$in" ) || operator.equals( "$nin" ) ) {
			final JsonArray flattened = new JsonArray();
			flatten( flattened, operand );
			if ( containsNull( operand ) && ( operator.equals( "$nin" ) || flattened.isEmpty() ) ) {
				// A not in predicate with a null element is never true, since the comparison with null is unknown.
				// For an in predicate, a null element can't match, so only the other elements matter
				return unknownPredicate();
			}
			if ( flattened.isEmpty() ) {
				throw new SQLException( "Pinecone does not support an empty list for the " + operator + " operator" );
			}
			return predicate( key, operator, flattened );
		}
		// A comparison with null is never true
		return isAbsent( operand ) ? unknownPredicate() : predicate( key, operator, operand );
	}

	private static boolean isParameterMarker(JsonElement element) {
		return element instanceof JsonObject object && object.size() == 1 && object.has( PineconeJsonHelper.PARAMETER_KEY );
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
				return resolve( PineconeJsonHelper.parseValue( operand.toString() ), parameterValues );
			}
			catch (JsonParseException e) {
				throw new SQLException( "Invalid filter operand: " + operand, e );
			}
		}
		return operand;
	}

	/**
	 * A predicate that matches no record, since a key can't both exist and not exist.
	 */
	private static JsonObject unknownPredicate() {
		final JsonArray operands = new JsonArray( 2 );
		operands.add( predicate( UNKNOWN_KEY, "$exists", new JsonPrimitive( true ) ) );
		operands.add( predicate( UNKNOWN_KEY, "$exists", new JsonPrimitive( false ) ) );
		final JsonObject contradiction = new JsonObject();
		contradiction.add( AND_OPERATOR, operands );
		return contradiction;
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
			// Pinecone requires at least two operands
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

	/**
	 * Pinecone can only compare numbers by range, so a temporal value is stored as milliseconds since the epoch.
	 */
	private static JsonPrimitive epochMillis(String timestamp) {
		return new JsonPrimitive( Instant.parse( isoTimestamp( timestamp ) ).toEpochMilli() );
	}

	private static String isoTimestamp(String timestamp) {
		// Normalize the format "yyyy-MM-dd HH:mm:ss.SSS[XXX]" to an ISO-8601 instant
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
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof DateWithCalendar dateWithCalendar ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, dateWithCalendar.date(), dateWithCalendar.calendar().getTimeZone() );
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof java.util.Calendar calendar ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, calendar, GMT );
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof LocalDate date ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, OffsetDateTime.of( date, LocalTime.MIN, ZoneOffset.UTC ), true, GMT );
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof LocalTime time ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, OffsetDateTime.of( LocalDate.EPOCH, time, ZoneOffset.UTC ), true, GMT );
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof LocalDateTime dateTime ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, OffsetDateTime.of( dateTime, ZoneOffset.UTC ), true, GMT );
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof Instant instant ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, instant, true, GMT );
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof OffsetDateTime offsetDateTime ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, offsetDateTime, true, GMT );
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof ZonedDateTime zonedDateTime ) {
			StringBuilderSqlAppender sb = new StringBuilderSqlAppender();
			DateTimeUtils.appendAsTimestampWithMillis( sb, zonedDateTime.toInstant(), true, GMT );
			return epochMillis( sb.toString() );
		}
		else if ( parameterValue instanceof PineconeSparseVector sparseVector ) {
			final JsonArray indices = new JsonArray( sparseVector.indices().length );
			for ( int index : sparseVector.indices() ) {
				indices.add( index );
			}
			final JsonArray values = new JsonArray( sparseVector.values().length );
			for ( float value : sparseVector.values() ) {
				values.add( value );
			}
			final JsonObject json = new JsonObject();
			json.add( "indices", indices );
			json.add( "values", values );
			return json;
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
			// Pinecone has no binary type, so binary data is stored as hex encoded string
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
		return new PineconeStatement( this );
	}

	@Override
	public PreparedStatement prepareStatement(String sql) throws SQLException {
		checkClosed();
		return new PineconePreparedStatement( this, sql );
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
		// todo (pinecone): figure out how to deal with auto-commit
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
		return new PineconeDatabaseMetaData( this );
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
		// todo (pinecone): use this to configure database?
	}

	@Override
	public String getCatalog() throws SQLException {
		checkClosed();
		return "";
	}

	@Override
	public void setSchema(String schema) throws SQLException {
		checkClosed();
		// todo (pinecone): use this to configure database?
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
		return new PineconeArray( typeName, elements );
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
