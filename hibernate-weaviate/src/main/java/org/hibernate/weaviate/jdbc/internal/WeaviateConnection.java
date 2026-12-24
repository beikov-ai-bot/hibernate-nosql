/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc.internal;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import io.weaviate.client6.v1.api.WeaviateApiException;
import io.weaviate.client6.v1.api.WeaviateClient;
import io.weaviate.client6.v1.api.collections.CollectionConfig;
import io.weaviate.client6.v1.api.collections.CollectionHandle;
import io.weaviate.client6.v1.api.collections.DataType;
import io.weaviate.client6.v1.api.collections.Property;
import io.weaviate.client6.v1.api.collections.Tokenization;
import io.weaviate.client6.v1.api.collections.VectorConfig;
import io.weaviate.client6.v1.api.collections.Vectors;
import io.weaviate.client6.v1.api.collections.WeaviateObject;
import io.weaviate.client6.v1.api.collections.data.DeleteManyResponse;
import io.weaviate.client6.v1.api.collections.data.InsertManyResponse;
import io.weaviate.client6.v1.api.collections.query.BaseQueryOptions;
import io.weaviate.client6.v1.api.collections.query.Filter;
import io.weaviate.client6.v1.api.collections.query.Metadata;
import io.weaviate.client6.v1.api.collections.query.SortBy;
import io.weaviate.client6.v1.api.collections.query.Target;
import io.weaviate.client6.v1.api.collections.vectorindex.Distance;
import io.weaviate.client6.v1.api.collections.vectorindex.Hnsw;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;
import org.hibernate.weaviate.jdbc.WeaviateArrayValue;
import org.hibernate.weaviate.jdbc.WeaviateBooleanValue;
import org.hibernate.weaviate.jdbc.WeaviateNullValue;
import org.hibernate.weaviate.jdbc.WeaviateNumberValue;
import org.hibernate.weaviate.jdbc.WeaviateOperator;
import org.hibernate.weaviate.jdbc.WeaviateParameterValue;
import org.hibernate.weaviate.jdbc.WeaviateSort;
import org.hibernate.weaviate.jdbc.WeaviateStringValue;
import org.hibernate.weaviate.jdbc.WeaviateValue;
import org.hibernate.weaviate.jdbc.WeaviateAdd;
import org.hibernate.weaviate.jdbc.AbstractWeaviateFilterableStatement;
import org.hibernate.weaviate.jdbc.AbstractWeaviateQuery;
import org.hibernate.weaviate.jdbc.WeaviateCreateCollection;
import org.hibernate.weaviate.jdbc.WeaviateDelete;
import org.hibernate.weaviate.jdbc.WeaviateDistanceFilter;
import org.hibernate.weaviate.jdbc.WeaviateDropCollection;
import org.hibernate.weaviate.jdbc.WeaviateGet;
import org.hibernate.weaviate.jdbc.WeaviateQuery;
import org.hibernate.weaviate.jdbc.WeaviateTruncateCollection;
import org.hibernate.weaviate.jdbc.WeaviateUpdate;
import org.hibernate.weaviate.jdbc.internal.WeaviateFilters.Condition;
import org.hibernate.sql.spi.StringBuilderSqlAppender;
import org.hibernate.type.descriptor.DateTimeUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.BigInteger;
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
import java.sql.SQLIntegrityConstraintViolationException;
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
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Executor;

import static org.hibernate.weaviate.jdbc.WeaviateJsonHelper.DISTANCE_FIELD_PREFIX;
import static org.hibernate.weaviate.jdbc.WeaviateJsonHelper.ID_KEY;
import static org.hibernate.weaviate.jdbc.WeaviateJsonHelper.VECTOR_FIELD_PREFIX;

/**
 * A JDBC connection that talks to Weaviate through the {@link WeaviateClient}, which uses the gRPC API
 * for queries and batches and the REST API for everything else.
 */
public class WeaviateConnection implements Connection {

	private static final TimeZone GMT = TimeZone.getTimeZone( "GMT" );
	private static final int PAGE_SIZE = 512;

	final WeaviateClient client;
	private final WeaviateObjectPatcher patcher;
	final String url;
	final String userName;
	// Whether to also use batch requests for additions that could replace an object that exists
	private final boolean forceInsertBatch;
	private volatile boolean closed;

	public WeaviateConnection(
			WeaviateClient client,
			WeaviateObjectPatcher patcher,
			String url,
			String userName,
			boolean forceInsertBatch) {
		this.patcher = patcher;
		this.forceInsertBatch = forceInsertBatch;
		this.client = client;
		this.url = url;
		this.userName = userName;
	}

	// -------------- Requests

	private interface Request<T> {
		T execute() throws IOException;
	}

	private static <T> T call(Request<T> request) throws SQLException {
		try {
			return request.execute();
		}
		catch (WeaviateApiException e) {
			throw new WeaviateRequestException( e );
		}
		catch (IOException | RuntimeException e) {
			throw new SQLException( "Weaviate request failed: " + e.getMessage(), e );
		}
	}

	private static class WeaviateRequestException extends SQLException {
		final Integer httpStatus;

		WeaviateRequestException(WeaviateApiException cause) {
			super( "Weaviate request failed: " + cause.getMessage(), cause );
			this.httpStatus = cause.isHTTP() ? cause.httpStatusCode() : null;
		}

		boolean isNotFound() {
			return httpStatus != null && httpStatus == 404;
		}

		boolean isUnprocessable() {
			return httpStatus != null && httpStatus == 422;
		}
	}

	private CollectionHandle<Map<String, Object>> collection(String name) {
		return client.collections.use( WeaviateFilters.collectionName( name ) );
	}

	String serverVersion() throws SQLException {
		checkClosed();
		return call( () -> client.meta().version() );
	}

	List<String> collectionNames() throws SQLException {
		checkClosed();
		final List<String> names = new ArrayList<>();
		for ( CollectionConfig config : call( client.collections::list ) ) {
			names.add( config.collectionName() );
		}
		return names;
	}

	/**
	 * The configuration of the collection, which tells the properties and named vectors that it has.
	 * It is not cached, since the collection can be changed by others at any time.
	 */
	private CollectionConfig collectionConfig(String name) throws SQLException {
		final String collectionName = WeaviateFilters.collectionName( name );
		final Optional<CollectionConfig> config = call( () -> client.collections.getConfig( collectionName ) );
		if ( config.isEmpty() ) {
			throw new SQLException( "The collection [" + collectionName + "] does not exist" );
		}
		return config.get();
	}

	private static Distance distance(String metric) throws SQLException {
		return switch ( metric == null ? "cosine" : metric ) {
			case "cosine" -> Distance.COSINE;
			case "l2" -> Distance.L2_SQUARED;
			case "ip" -> Distance.DOT;
			case "l1" -> Distance.MANHATTAN;
			case "hamming" -> Distance.HAMMING;
			default -> throw new SQLException( "Unsupported metric [" + metric
					+ "], expected one of: cosine, l2, ip, l1, hamming" );
		};
	}

	// -------------- Schema operations

	void createCollection(WeaviateCreateCollection definition) throws SQLException {
		checkClosed();
		final String collectionName = WeaviateFilters.collectionName( definition.getCollection() );
		final List<Property> properties = new ArrayList<>();
		if ( definition.getProperties() != null ) {
			for ( Map.Entry<String, WeaviateCreateCollection.Property> entry : definition.getProperties().entrySet() ) {
				final String dataType = entry.getValue().dataType();
				if ( !DataType.KNOWN_TYPES.contains( dataType ) ) {
					throw new SQLException( "Unsupported data type [" + dataType + "] for the property ["
							+ entry.getKey() + "] of the collection [" + collectionName + "]" );
				}
				final Property.Builder property = new Property.Builder( entry.getKey(), dataType );
				if ( dataType.equals( DataType.TEXT ) || dataType.equals( DataType.TEXT_ARRAY ) ) {
					// Match the whole value rather than the words of a text. There is no keyword search
					property.tokenization( Tokenization.FIELD ).indexSearchable( false );
				}
				if ( entry.getValue().indexRangeFilters() ) {
					property.indexRangeFilters( true );
				}
				properties.add( property.build() );
			}
		}
		final Map<String, VectorConfig> vectors = new LinkedHashMap<>();
		if ( definition.getVectors() != null ) {
			for ( Map.Entry<String, WeaviateCreateCollection.Vector> entry : definition.getVectors().entrySet() ) {
				final Distance distance = distance( entry.getValue().metric() );
				final Map.Entry<String, VectorConfig> vector = VectorConfig.selfProvided(
						entry.getKey(),
						vectorizer -> vectorizer.vectorIndex( Hnsw.of( hnsw -> hnsw.distance( distance ) ) )
				);
				vectors.put( vector.getKey(), vector.getValue() );
			}
		}
		call( () -> client.collections.create(
				collectionName,
				collection -> collection.properties( properties )
						.vectorConfig( vectors )
						// Required for filtering by the null state of a property
						.invertedIndex( index -> index.indexNulls( true ) )
		) );
	}

	void dropCollection(WeaviateDropCollection definition) throws SQLException {
		checkClosed();
		final String collectionName = WeaviateFilters.collectionName( definition.getCollection() );
		// Dropping a collection that does not exist is not an error
		call( () -> {
			client.collections.delete( collectionName );
			return null;
		} );
	}

	int truncateCollection(WeaviateTruncateCollection definition) throws SQLException {
		checkClosed();
		delete( definition.getCollection(), Condition.ALWAYS.requireFilter() );
		return 0;
	}

	// -------------- Data manipulation

	/**
	 * A record of a statement, as what the client expects.
	 */
	private record ObjectData(
			String id,
			Map<String, Object> properties,
			List<String> removedProperties,
			List<Vectors> vectors,
			List<String> removedVectors) {

		ObjectData(String id) {
			this( id, new LinkedHashMap<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>() );
		}

		Vectors[] vectorArray() {
			return vectors.toArray( new Vectors[0] );
		}
	}

	private ObjectData toObjectData(
			String collectionName,
			Map<String, WeaviateValue> record,
			Object[] parameterValues) throws SQLException {
		String id = null;
		for ( Map.Entry<String, WeaviateValue> entry : record.entrySet() ) {
			if ( entry.getKey().equals( ID_KEY ) ) {
				final JsonElement value = resolve( entry.getValue(), parameterValues );
				if ( WeaviateFilters.isAbsent( value ) ) {
					throw new SQLException( "The value for [" + ID_KEY + "] in a record of the collection ["
							+ collectionName + "] is null" );
				}
				id = WeaviateFilters.toUuid( value );
			}
		}
		final ObjectData data = new ObjectData( id );
		for ( Map.Entry<String, WeaviateValue> entry : record.entrySet() ) {
			final String field = entry.getKey();
			if ( field.equals( ID_KEY ) ) {
				continue;
			}
			final JsonElement value = resolve( entry.getValue(), parameterValues );
			if ( field.startsWith( VECTOR_FIELD_PREFIX ) ) {
				final String vectorName = field.substring( VECTOR_FIELD_PREFIX.length() );
				if ( WeaviateFilters.isAbsent( value ) ) {
					// An object simply has no vector of that name, if the value is null
					data.removedVectors().add( vectorName );
				}
				else {
					data.vectors().add( Vectors.of( vectorName, toVector( vectorName, value ) ) );
				}
			}
			else if ( WeaviateFilters.isAbsent( value ) ) {
				// Weaviate does not store null, so a null value is a property that is absent
				data.removedProperties().add( WeaviateFilters.propertyName( field ) );
			}
			else {
				data.properties().put( WeaviateFilters.propertyName( field ), toPropertyValue( field, value ) );
			}
		}
		return data;
	}

	/**
	 * Whether multiple objects of the statement are sent with a single batch request,
	 * which replaces an object with an id that already exists.
	 */
	boolean isBatchable(WeaviateAdd definition) {
		return definition.getMode() == WeaviateAdd.Mode.UPSERT
				|| definition.getMode() == WeaviateAdd.Mode.INSERT && forceInsertBatch;
	}

	int executeAdd(WeaviateAdd definition, List<Object[]> parameterValueSets) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		final List<ObjectData> objects = new ArrayList<>();
		for ( Object[] parameterValues : parameterValueSets ) {
			for ( Map<String, WeaviateValue> record : definition.getRecords() ) {
				final ObjectData data = toObjectData( collectionName, record, parameterValues );
				if ( data.id() == null ) {
					throw new SQLException( "No value for [" + ID_KEY
							+ "] in a record of the collection [" + collectionName + "] given" );
				}
				objects.add( data );
			}
		}
		if ( objects.isEmpty() ) {
			return 0;
		}
		final CollectionHandle<Map<String, Object>> collection = collection( collectionName );
		final WeaviateAdd.Mode mode = definition.getMode();
		if ( mode != WeaviateAdd.Mode.UPSERT && ( objects.size() == 1 || !isBatchable( definition ) ) ) {
			// As opposed to a batch request, the creation of a single object fails if the id already exists
			final boolean ignoreExisting = mode == WeaviateAdd.Mode.INSERT_IF_ABSENT;
			int created = 0;
			for ( ObjectData data : objects ) {
				try {
					call( () -> collection.data.insert(
							data.properties(),
							object -> object.uuid( data.id() ).vectors( data.vectorArray() )
					) );
				}
				catch (WeaviateRequestException e) {
					if ( e.isUnprocessable() && e.getMessage().contains( "already exists" ) ) {
						if ( ignoreExisting ) {
							continue;
						}
						throw new SQLIntegrityConstraintViolationException( e.getMessage(), "23505", e );
					}
					throw e;
				}
				created++;
			}
			return created;
		}
		final List<WeaviateObject<Map<String, Object>>> weaviateObjects = new ArrayList<>( objects.size() );
		for ( ObjectData data : objects ) {
			weaviateObjects.add( WeaviateObject.of(
					object -> object.uuid( data.id() ).properties( data.properties() ).vectors( data.vectorArray() )
			) );
		}
		final InsertManyResponse response = call( () -> collection.data.insertMany( weaviateObjects ) );
		if ( response.errors() != null && !response.errors().isEmpty() ) {
			throw new SQLException( "Weaviate rejected " + response.errors().size() + " of " + objects.size()
					+ " objects of the collection [" + collectionName + "]: " + response.errors().get( 0 ) );
		}
		return objects.size();
	}

	int executeUpdate(WeaviateUpdate definition, Object[] parameterValues) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		int updateCount = 0;
		// The ids of the objects to apply the records to, in case a record has no id
		List<String> targetIds = null;
		for ( Map<String, WeaviateValue> record : definition.getRecords() ) {
			final ObjectData data = toObjectData( collectionName, record, parameterValues );
			final List<String> ids;
			if ( data.id() != null ) {
				ids = List.of( data.id() );
			}
			else {
				if ( targetIds == null ) {
					final List<String> statementIds = resolveIds( definition.getIds(), parameterValues );
					final JsonElement where = resolveWhere( definition, parameterValues );
					if ( statementIds != null && statementIds.size() == 1 && where == null ) {
						// Weaviate rejects the update of an object that does not exist, so there is no need to select it
						targetIds = statementIds;
					}
					else {
						// Weaviate can only update an object by id, so select the ids of the matching objects first
						final Condition condition = WeaviateFilters.toCondition( where, statementIds );
						targetIds = condition.isNever() ? List.of() : fetchIds( collectionName, condition );
					}
				}
				ids = targetIds;
			}
			for ( String id : ids ) {
				if ( update( collectionName, id, data, definition.isComplete() ) ) {
					updateCount++;
				}
			}
		}
		return updateCount;
	}

	/**
	 * Updates the object and returns whether it exists.
	 */
	private boolean update(String collectionName, String id, ObjectData data, boolean complete) throws SQLException {
		final CollectionHandle<Map<String, Object>> collection = collection( collectionName );
		try {
			if ( data.removedProperties().isEmpty() && data.removedVectors().isEmpty() ) {
				// Only changes the given properties and vectors
				call( () -> {
					collection.data.update( id, object -> object.properties( data.properties() ).vectors( data.vectorArray() ) );
					return null;
				} );
				return true;
			}
			if ( data.removedVectors().isEmpty() ) {
				// A partial update removes a property that is null, which the client can't send
				final Map<String, float[]> vectors = new LinkedHashMap<>();
				for ( Vectors vector : data.vectors() ) {
					for ( String vectorName : vector.asMap().keySet() ) {
						vectors.put( vectorName, vector.getSingle( vectorName ) );
					}
				}
				return patcher.patch(
						WeaviateFilters.collectionName( collectionName ),
						id,
						data.properties(),
						data.removedProperties(),
						vectors
				);
			}
			// Weaviate can only remove a vector by replacing the object
			if ( complete ) {
				// The data is all that the object consists of, so the object can be replaced without reading it
				call( () -> {
					collection.data.replace( id, object -> object.properties( data.properties() ).vectors( data.vectorArray() ) );
					return null;
				} );
				return true;
			}
			// What the data does not hold has to be read, in order to retain it
			final CollectionConfig config = collectionConfig( collectionName );
			final List<String> propertyNames = new ArrayList<>();
			for ( Property property : config.properties() ) {
				propertyNames.add( property.propertyName() );
			}
			final List<String> vectorNames = new ArrayList<>( config.vectors().keySet() );
			final Optional<WeaviateObject<Map<String, Object>>> existing = call( () -> collection.query.fetchObjectById(
					id,
					query -> {
						if ( !propertyNames.isEmpty() ) {
							query.returnProperties( propertyNames );
						}
						if ( !vectorNames.isEmpty() ) {
							query.includeVector( vectorNames );
						}
						return query;
					}
			) );
			if ( existing.isEmpty() ) {
				return false;
			}
			final Map<String, Object> properties = new LinkedHashMap<>();
			existing.get().properties().forEach( (name, value) -> {
				if ( value != null ) {
					properties.put( name, value );
				}
			} );
			data.removedProperties().forEach( properties::remove );
			properties.putAll( data.properties() );
			final List<Vectors> vectors = new ArrayList<>( data.vectors() );
			final Vectors existingVectors = existing.get().vectors();
			for ( String vectorName : vectorNames ) {
				if ( !data.removedVectors().contains( vectorName ) && existingVectors != null
						&& existingVectors.contains( vectorName ) && !contains( data.vectors(), vectorName ) ) {
					vectors.add( Vectors.of( vectorName, existingVectors.getSingle( vectorName ) ) );
				}
			}
			call( () -> {
				collection.data.replace(
						id,
						object -> object.properties( properties ).vectors( vectors.toArray( new Vectors[0] ) )
				);
				return null;
			} );
			return true;
		}
		catch (WeaviateRequestException e) {
			if ( e.isNotFound() ) {
				// The object does not exist, or was deleted in the meantime
				return false;
			}
			throw e;
		}
	}

	private static boolean contains(List<Vectors> vectors, String vectorName) {
		for ( Vectors vector : vectors ) {
			if ( vector.contains( vectorName ) ) {
				return true;
			}
		}
		return false;
	}

	int executeDelete(WeaviateDelete definition, Object[] parameterValues) throws SQLException {
		checkClosed();
		final Condition condition = WeaviateFilters.toCondition(
				resolveWhere( definition, parameterValues ),
				resolveIds( definition.getIds(), parameterValues )
		);
		return condition.isNever() ? 0 : (int) delete( definition.getCollection(), condition.requireFilter() );
	}

	/**
	 * Deletes the objects that match the filter and returns the number of deleted objects.
	 * Weaviate limits the number of objects that a single request deletes.
	 */
	private long delete(String collectionName, Filter filter) throws SQLException {
		final CollectionHandle<Map<String, Object>> collection = collection( collectionName );
		long deleted = 0;
		while ( true ) {
			final DeleteManyResponse response = call( () -> collection.data.deleteMany( filter ) );
			if ( response.failed() > 0 ) {
				throw new SQLException( "Weaviate failed to delete " + response.failed() + " of " + response.matches()
						+ " objects of the collection [" + collectionName + "]" );
			}
			deleted += response.successful();
			if ( response.successful() < PAGE_SIZE ) {
				// The limit is 10000 by default, so there is nothing left, unless the limit was lowered a lot,
				// in which case one more request finds nothing
				return deleted;
			}
		}
	}

	private long count(String collectionName, Condition condition) throws SQLException {
		if ( condition.isNever() ) {
			return 0;
		}
		final CollectionHandle<Map<String, Object>> collection = collection( collectionName );
		final Long count = call( () -> collection.aggregate.overAll( aggregation -> {
			aggregation.includeTotalCount( true );
			if ( condition.filter() != null ) {
				aggregation.filters( condition.filter() );
			}
			return aggregation;
		} ).totalCount() );
		return count == null ? 0 : count;
	}

	private List<String> fetchIds(String collectionName, Condition condition) throws SQLException {
		final List<String> result = new ArrayList<>();
		scroll( collectionName, condition, null, 0, null, object -> result.add( object.uuid() ) );
		return result;
	}

	private interface ObjectConsumer {
		void accept(WeaviateObject<Map<String, Object>> object) throws SQLException;
	}

	/**
	 * What to return for the objects of a query.
	 */
	private record Selection(List<String> properties, List<String> vectors) {

		void applyTo(BaseQueryOptions.Builder<?, ?> query) {
			if ( !properties.isEmpty() ) {
				query.returnProperties( properties );
			}
			if ( !vectors.isEmpty() ) {
				query.includeVector( vectors );
			}
		}
	}

	/**
	 * Passes the objects that match the condition to the consumer in the order of their ids,
	 * which are fetched page by page, since Weaviate limits the number of objects that a query returns.
	 */
	private void scroll(
			String collectionName,
			Condition condition,
			Selection selection,
			long offset,
			Long limit,
			ObjectConsumer consumer) throws SQLException {
		final CollectionHandle<Map<String, Object>> collection = collection( collectionName );
		long skipped = 0;
		long consumed = 0;
		String lastId = null;
		while ( limit == null || consumed < limit ) {
			final String after = lastId;
			final int pageSize = limit == null
					? PAGE_SIZE
					: (int) Math.min( PAGE_SIZE, offset - skipped + limit - consumed );
			final List<WeaviateObject<Map<String, Object>>> objects = call( () -> collection.query.fetchObjects( query -> {
				query.limit( pageSize );
				if ( selection != null ) {
					selection.applyTo( query );
				}
				if ( condition.isAlways() ) {
					// The cursor iterates the objects in the order of their ids, but can't be combined with a filter
					if ( after != null ) {
						query.after( after );
					}
				}
				else {
					query.sort( SortBy.uuid().asc() );
					query.filters(
							after == null
									? condition.filter()
									: Filter.and( condition.filter(), Filter.uuid().gt( after ) )
					);
				}
				return query;
			} ).objects() );
			for ( WeaviateObject<Map<String, Object>> object : objects ) {
				if ( skipped < offset ) {
					skipped++;
				}
				else if ( limit == null || consumed < limit ) {
					consumer.accept( object );
					consumed++;
				}
				lastId = object.uuid();
			}
			if ( objects.size() < pageSize ) {
				return;
			}
		}
	}

	// -------------- Queries

	/**
	 * The result of a query, with one value per field for every row.
	 */
	record QueryResult(List<String> fields, List<Object[]> rows) {
	}

	QueryResult executeGet(WeaviateGet definition, Object[] parameterValues) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		final List<String> ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		final Condition condition = WeaviateFilters.toCondition( where, ids );
		if ( definition.isCount() ) {
			final long count = count( collectionName, condition );
			return new QueryResult( countFields( definition ), List.<Object[]>of( new Object[] { count } ) );
		}
		final List<WeaviateObject<Map<String, Object>>> objects = new ArrayList<>();
		final long offset = definition.getOffset() == null ? 0 : definition.getOffset();
		final Long limit = definition.getLimit();
		final Selection selection = selection( definition );
		final CollectionHandle<Map<String, Object>> collection = collection( collectionName );
		if ( condition.isNever() || limit != null && limit == 0 ) {
			// Nothing can match
		}
		else if ( definition.getOrderBy() != null && !definition.getOrderBy().isEmpty() ) {
			final List<SortBy> sort = new ArrayList<>( definition.getOrderBy().size() );
			for ( WeaviateSort criterion : definition.getOrderBy() ) {
				final SortBy sortBy = criterion.field().equals( ID_KEY )
						? SortBy.uuid()
						: SortBy.property( WeaviateFilters.propertyName( criterion.field() ) );
				sort.add( criterion.descending() ? sortBy.desc() : sortBy.asc() );
			}
			long pageOffset = offset;
			while ( limit == null || objects.size() < limit ) {
				final int pageSize = limit == null ? PAGE_SIZE : (int) Math.min( PAGE_SIZE, limit - objects.size() );
				final int queryOffset = (int) pageOffset;
				final List<WeaviateObject<Map<String, Object>>> page = call( () -> collection.query.fetchObjects( query -> {
					query.sort( sort ).limit( pageSize );
					if ( queryOffset != 0 ) {
						query.offset( queryOffset );
					}
					if ( condition.filter() != null ) {
						query.filters( condition.filter() );
					}
					selection.applyTo( query );
					return query;
				} ).objects() );
				objects.addAll( page );
				pageOffset += page.size();
				if ( page.size() < pageSize ) {
					break;
				}
			}
		}
		else if ( ids != null && ids.size() == 1 && where == null ) {
			if ( offset == 0 ) {
				call( () -> collection.query.fetchObjectById( ids.get( 0 ), query -> {
					if ( !selection.properties().isEmpty() ) {
						query.returnProperties( selection.properties() );
					}
					if ( !selection.vectors().isEmpty() ) {
						query.includeVector( selection.vectors() );
					}
					return query;
				} ) ).ifPresent( objects::add );
			}
		}
		else {
			scroll( collectionName, condition, selection, offset, limit, objects::add );
		}
		return toResult( definition, objects, 0, null, parameterValues );
	}

	QueryResult executeQuery(WeaviateQuery definition, Object[] parameterValues) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		final List<String> ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		final JsonElement queryVectorJson = resolve( definition.getQueryVector(), parameterValues );
		if ( !queryVectorJson.isJsonArray() ) {
			throw new SQLException( "A nearest neighbor search requires a query vector" );
		}
		final float[] queryVector = toVector( "query vector", queryVectorJson );
		final Condition condition = WeaviateFilters.toCondition( where, ids );
		final long offset = definition.getOffset() == null ? 0 : definition.getOffset();
		final List<WeaviateObject<Map<String, Object>>> objects = new ArrayList<>();
		if ( !condition.isNever() ) {
			final List<WeaviateDistanceFilter> distanceFilters = definition.getDistanceFilters();
			boolean prefixFilter = true;
			Float maxDistance = null;
			if ( distanceFilters != null ) {
				final DistanceFunction distanceFunction = DistanceFunction.of( definition.getDistanceFunction() );
				for ( WeaviateDistanceFilter distanceFilter : distanceFilters ) {
					if ( distanceFunction.isPrefixFilter( distanceFilter.operator() ) ) {
						final JsonElement value = resolve( distanceFilter.value(), parameterValues );
						if ( maxDistance == null && !WeaviateFilters.isAbsent( value ) ) {
							maxDistance = distanceFunction.maxDistance( value.getAsDouble() );
						}
					}
					else {
						prefixFilter = false;
					}
				}
			}
			// Weaviate requires the amount of nearest neighbors to return. A distance restriction is applied
			// by the driver, so in order to consider all objects, as many as there are matching objects are requested
			final long resultCount = definition.getLimit() != null && prefixFilter
					? definition.getLimit() + offset
					: count( collectionName, condition );
			if ( resultCount > Integer.MAX_VALUE ) {
				throw new SQLException( "A nearest neighbor search can't return " + resultCount + " objects" );
			}
			if ( resultCount != 0 ) {
				final Selection selection = selection( definition );
				final Float distanceThreshold = maxDistance;
				final String using = definition.getUsing();
				final CollectionHandle<Map<String, Object>> collection = collection( collectionName );
				objects.addAll( call( () -> collection.query.nearVector(
						using == null || using.isEmpty() ? Target.vector( queryVector ) : Target.vector( using, queryVector ),
						query -> {
							query.limit( (int) resultCount ).returnMetadata( Metadata.DISTANCE );
							if ( condition.filter() != null ) {
								query.filters( condition.filter() );
							}
							if ( distanceThreshold != null ) {
								query.distance( distanceThreshold );
							}
							selection.applyTo( query );
							return query;
						}
				).objects() ) );
			}
		}
		return toResult( definition, objects, offset, definition.getLimit(), parameterValues );
	}

	private static List<String> countFields(AbstractWeaviateQuery definition) {
		return definition.getFields() == null || definition.getFields().isEmpty()
				? List.of( "count" )
				: definition.fieldLabels();
	}

	private static boolean isPropertyField(String field) {
		return !field.equals( ID_KEY ) && !field.startsWith( DISTANCE_FIELD_PREFIX ) && !field.startsWith( VECTOR_FIELD_PREFIX );
	}

	/**
	 * Determines the properties and vectors to request. Without fields, everything is requested,
	 * except for blob properties, which Weaviate only returns on request.
	 */
	private Selection selection(AbstractWeaviateQuery definition) throws SQLException {
		final List<String> properties = new ArrayList<>();
		final List<String> vectors = new ArrayList<>();
		if ( definition.getFields() == null ) {
			vectors.addAll( collectionConfig( definition.getCollection() ).vectors().keySet() );
		}
		else {
			for ( String field : definition.fieldNames() ) {
				if ( field.startsWith( VECTOR_FIELD_PREFIX ) ) {
					vectors.add( field.substring( VECTOR_FIELD_PREFIX.length() ) );
				}
				else if ( isPropertyField( field ) ) {
					properties.add( WeaviateFilters.propertyName( field ) );
				}
			}
		}
		return new Selection( properties, vectors );
	}

	private QueryResult toResult(
			AbstractWeaviateQuery definition,
			List<WeaviateObject<Map<String, Object>>> objects,
			long offset,
			Long limit,
			Object[] parameterValues) throws SQLException {
		// The fields, and the labels of the columns that they produce
		final List<String> fields;
		final List<String> labels;
		if ( definition.getFields() == null ) {
			// Without fields, expose everything that was returned
			final TreeSet<String> propertyNames = new TreeSet<>();
			final TreeSet<String> vectorNames = new TreeSet<>();
			for ( WeaviateObject<Map<String, Object>> object : objects ) {
				if ( object.properties() != null ) {
					propertyNames.addAll( object.properties().keySet() );
				}
				if ( object.vectors() != null ) {
					vectorNames.addAll( object.vectors().asMap().keySet() );
				}
			}
			fields = new ArrayList<>( propertyNames.size() + vectorNames.size() + 1 );
			fields.add( ID_KEY );
			fields.addAll( propertyNames );
			for ( String vectorName : vectorNames ) {
				fields.add( VECTOR_FIELD_PREFIX + vectorName );
			}
			labels = fields;
		}
		else {
			fields = definition.fieldNames();
			labels = definition.fieldLabels();
		}
		// Determine what every field refers to upfront, to avoid comparing names for every row
		final int fieldCount = fields.size();
		final int[] fieldKinds = new int[fieldCount];
		// The name of the vector or the property that a field refers to
		final String[] fieldNames = new String[fieldCount];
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
			else if ( field.startsWith( VECTOR_FIELD_PREFIX ) ) {
				fieldKinds[j] = VECTOR_FIELD;
				fieldNames[j] = field.substring( VECTOR_FIELD_PREFIX.length() );
			}
			else {
				fieldKinds[j] = PROPERTY_FIELD;
				fieldNames[j] = WeaviateFilters.propertyName( field );
			}
		}
		final WeaviateQuery search = definition instanceof WeaviateQuery query ? query : null;
		final List<WeaviateDistanceFilter> distanceFilters = search == null ? null : search.getDistanceFilters();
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
				final JsonElement value = resolve( distanceFilters.get( i ).value(), parameterValues );
				if ( WeaviateFilters.isAbsent( value ) ) {
					// A comparison with null is never true
					return new QueryResult( labels, List.of() );
				}
				distanceFilterValues[i] = value.getAsDouble();
			}
		}
		final List<Object[]> rows = new ArrayList<>( objects.size() );
		long skipped = 0;
		for ( WeaviateObject<Map<String, Object>> object : objects ) {
			final Float rawDistance = object.queryMetadata() == null ? null : object.queryMetadata().distance();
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
			final Object[] row = new Object[fieldCount];
			for ( int j = 0; j < fieldCount; j++ ) {
				switch ( fieldKinds[j] ) {
					case ID_FIELD:
						row[j] = object.uuid();
						break;
					case DISTANCE_FIELD:
						row[j] = fieldDistanceFunctions[j].distance( rawDistance );
						break;
					case VECTOR_FIELD:
						row[j] = object.vectors() != null && object.vectors().contains( fieldNames[j] )
								? object.vectors().getSingle( fieldNames[j] )
								: null;
						break;
					default:
						row[j] = object.properties() == null ? null : toJavaValue( object.properties().get( fieldNames[j] ) );
						break;
				}
			}
			rows.add( row );
		}
		return new QueryResult( labels, rows );
	}

	private static boolean matches(
			Double distance,
			List<WeaviateDistanceFilter> distanceFilters,
			double[] distanceFilterValues) throws SQLException {
		if ( distance == null ) {
			return false;
		}
		for ( int i = 0; i < distanceFilterValues.length; i++ ) {
			// Weaviate computes distances with 32-bit floats
			final int comparison = Float.compare( distance.floatValue(), (float) distanceFilterValues[i] );
			final boolean matches = switch ( distanceFilters.get( i ).operator() ) {
				case EQ -> comparison == 0;
				case NE -> comparison != 0;
				case GT -> comparison > 0;
				case GTE -> comparison >= 0;
				case LT -> comparison < 0;
				case LTE -> comparison <= 0;
			};
			if ( !matches ) {
				return false;
			}
		}
		return true;
	}

	private static final int PROPERTY_FIELD = 0;
	private static final int ID_FIELD = 1;
	private static final int DISTANCE_FIELD = 2;
	private static final int VECTOR_FIELD = 3;

	/**
	 * Converts the distance as returned by Weaviate to the value of a distance function. Weaviate returns
	 * the squared distance for the euclidean metric and the negative inner product for the dot product metric.
	 */
	private enum DistanceFunction {
		// The distance that Weaviate returns is the value of the function
		RAW,
		EUCLIDEAN,
		INNER_PRODUCT;

		static DistanceFunction of(String distanceFunction) throws SQLException {
			return switch ( distanceFunction ) {
				case "cosine_distance", "euclidean_squared_distance", "l1_distance", "negative_inner_product",
						"hamming_distance" -> RAW;
				case "euclidean_distance" -> EUCLIDEAN;
				case "inner_product" -> INNER_PRODUCT;
				default -> throw new SQLException( "Unsupported distance function: " + distanceFunction );
			};
		}

		Double distance(Float rawDistance) {
			if ( rawDistance == null ) {
				return null;
			}
			final double distance = rawDistance;
			return switch ( this ) {
				case RAW -> distance;
				case EUCLIDEAN -> Math.sqrt( Math.max( distance, 0D ) );
				// Avoid a negative zero
				case INNER_PRODUCT -> distance == 0D ? 0D : -distance;
			};
		}

		/**
		 * Whether a filter with the operator only cuts off the far end of the result, which Weaviate returns
		 * ordered from the nearest to the farthest object, so that it can safely be applied on the nearest N objects.
		 */
		boolean isPrefixFilter(WeaviateOperator operator) {
			return this == INNER_PRODUCT
					? operator == WeaviateOperator.GT || operator == WeaviateOperator.GTE
					: operator == WeaviateOperator.LT || operator == WeaviateOperator.LTE;
		}

		/**
		 * Converts the bound of a prefix filter to the maximum distance of Weaviate, which is slightly relaxed
		 * to account for the limited precision of the conversion, since the driver applies the exact restriction
		 * on the result.
		 */
		float maxDistance(double value) {
			final double distance = switch ( this ) {
				case RAW -> value;
				case EUCLIDEAN -> value < 0D ? value : value * value;
				case INNER_PRODUCT -> -value;
			};
			final float tolerance = Math.max( Math.abs( (float) distance ) * 1e-5f, 1e-6f );
			return (float) distance + tolerance;
		}
	}

	// -------------- Value conversion

	/**
	 * Converts a property value as returned by the client to what the result set expects, which is a string
	 * for a timestamp, a UUID and binary data, and an array for a list.
	 */
	private static Object toJavaValue(Object value) {
		if ( value instanceof OffsetDateTime dateTime ) {
			return dateTime.toInstant().toString();
		}
		else if ( value instanceof UUID uuid ) {
			return uuid.toString();
		}
		else if ( value instanceof List<?> list ) {
			final Object[] values = new Object[list.size()];
			for ( int i = 0; i < values.length; i++ ) {
				values[i] = toJavaValue( list.get( i ) );
			}
			return values;
		}
		else if ( value instanceof Map<?, ?> map ) {
			// A nested object
			return WeaviateJsonHelper.toJson( new Gson().toJsonTree( map ) );
		}
		return value;
	}

	/**
	 * Converts the value of a property for storing it. Weaviate stores an integer as 64-bit float,
	 * so an integer that can't be represented exactly is rejected instead of silently storing a different one.
	 */
	private static Object toPropertyValue(String property, JsonElement json) throws SQLException {
		if ( json instanceof JsonPrimitive primitive ) {
			if ( primitive.isString() ) {
				return primitive.getAsString();
			}
			else if ( primitive.isBoolean() ) {
				return primitive.getAsBoolean();
			}
			else if ( !( primitive.getAsNumber() instanceof BigInteger ) && !( primitive.getAsNumber() instanceof BigDecimal )
					&& WeaviateFilters.isIntegral( primitive ) ) {
				// A big integer or decimal is stored as number, whereas the property of any other integer is an int
				final long value;
				try {
					value = primitive.getAsBigInteger().longValueExact();
				}
				catch (ArithmeticException | NumberFormatException e) {
					throw inexactInteger( property, primitive );
				}
				if ( !WeaviateFilters.isExactInteger( value ) ) {
					throw inexactInteger( property, primitive );
				}
				return value;
			}
			final double value = primitive.getAsDouble();
			if ( Double.isNaN( value ) || Double.isInfinite( value ) ) {
				throw new SQLException( "Weaviate can't store the value [" + primitive + "] of the property [" + property + "]" );
			}
			return value;
		}
		else if ( json instanceof JsonArray array ) {
			final List<Object> values = new ArrayList<>( array.size() );
			boolean hasLong = false;
			boolean hasDouble = false;
			for ( JsonElement element : array ) {
				if ( WeaviateFilters.isAbsent( element ) ) {
					throw new SQLException( "Weaviate does not support null as element of the array property [" + property + "]" );
				}
				final Object value = toPropertyValue( property, element );
				hasLong = hasLong || value instanceof Long;
				hasDouble = hasDouble || value instanceof Double;
				values.add( value );
			}
			if ( hasLong && hasDouble ) {
				// The elements of an array must be of the same type
				values.replaceAll( value -> value instanceof Long number ? (Object) number.doubleValue() : value );
			}
			return values;
		}
		throw new SQLException( "Weaviate does not support the value [" + json + "] for the property [" + property + "]" );
	}

	private static SQLException inexactInteger(String property, JsonPrimitive value) {
		return new SQLException( "Weaviate can't store the integer [" + value + "] of the property [" + property
				+ "] exactly, since it only supports integers from -2^53 to 2^53" );
	}

	private static float[] toVector(String name, JsonElement json) throws SQLException {
		if ( !( json instanceof JsonArray array ) ) {
			throw new SQLException( "Expected an array of numbers for the vector [" + name + "], but got: " + json );
		}
		final float[] vector = new float[array.size()];
		for ( int i = 0; i < vector.length; i++ ) {
			vector[i] = array.get( i ).getAsFloat();
		}
		return vector;
	}

	// -------------- Parameter resolution

	private List<String> resolveIds(List<WeaviateValue> ids, Object[] parameterValues) throws SQLException {
		if ( ids == null ) {
			return null;
		}
		final JsonArray values = new JsonArray( ids.size() );
		for ( WeaviateValue id : ids ) {
			values.add( resolve( id, parameterValues ) );
		}
		return WeaviateFilters.toUuids( values );
	}

	/**
	 * Converts the value to JSON, replacing parameter markers with the bound values.
	 */
	private JsonElement resolve(WeaviateValue value, Object[] parameterValues) throws SQLException {
		if ( value == null || value instanceof WeaviateNullValue ) {
			return JsonNull.INSTANCE;
		}
		else if ( value instanceof WeaviateParameterValue parameter ) {
			final int index = parameter.index();
			if ( index < 0 || index >= parameterValues.length ) {
				throw new SQLException( "No value bound for parameter with index: " + index );
			}
			final Object parameterValue = parameterValues[index];
			final JsonElement json = toJson( parameterValue );
			if ( ( parameterValue instanceof byte[] || parameterValue instanceof Blob || parameterValue instanceof InputStream )
					&& json.getAsString().isEmpty() ) {
				throw new SQLException( "Weaviate can't store empty binary data, use null instead" );
			}
			return json;
		}
		else if ( value instanceof WeaviateArrayValue array ) {
			final JsonArray result = new JsonArray( array.elements().size() );
			for ( WeaviateValue element : array.elements() ) {
				result.add( resolve( element, parameterValues ) );
			}
			return result;
		}
		else if ( value instanceof WeaviateStringValue string ) {
			return new JsonPrimitive( string.value() );
		}
		else if ( value instanceof WeaviateNumberValue number ) {
			return new JsonPrimitive( number.value() );
		}
		else {
			return new JsonPrimitive( ( (WeaviateBooleanValue) value ).value() );
		}
	}

	/**
	 * Parses the filter of the statement and replaces the parameter markers with the bound values.
	 */
	private JsonElement resolveWhere(AbstractWeaviateFilterableStatement definition, Object[] parameterValues) throws SQLException {
		final String where = definition.getWhere();
		if ( where == null ) {
			return null;
		}
		final JsonElement filter;
		try {
			filter = WeaviateJsonHelper.parse( where );
		}
		catch (JsonParseException e) {
			throw new SQLException( "Invalid filter: " + where, e );
		}
		return filter.isJsonNull() ? null : resolveMarkers( filter, parameterValues );
	}

	private JsonElement resolveMarkers(JsonElement element, Object[] parameterValues) throws SQLException {
		if ( element instanceof JsonArray array ) {
			final JsonArray result = new JsonArray( array.size() );
			for ( JsonElement arrayElement : array ) {
				result.add( resolveMarkers( arrayElement, parameterValues ) );
			}
			return result;
		}
		else if ( element instanceof JsonObject object ) {
			if ( object.size() == 1
					&& ( object.has( WeaviateJsonHelper.PARAMETER_KEY ) || object.has( WeaviateJsonHelper.NULL_KEY ) ) ) {
				try {
					return resolve( WeaviateJsonHelper.parseValue( object.toString() ), parameterValues );
				}
				catch (JsonParseException e) {
					throw new SQLException( "Invalid filter operand: " + object, e );
				}
			}
			final JsonObject result = new JsonObject();
			for ( Map.Entry<String, JsonElement> entry : object.entrySet() ) {
				result.add( entry.getKey(), resolveMarkers( entry.getValue(), parameterValues ) );
			}
			return result;
		}
		return element;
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
			// Weaviate expects binary data as Base64 encoded string
			return new JsonPrimitive( Base64.getEncoder().encodeToString( bytes ) );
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
				return new JsonPrimitive( Base64.getEncoder().encodeToString( inputStream.readAllBytes() ) );
			}
			catch (IOException e) {
				throw new SQLException( "Couldn't extract bytes to bind parameter value", e );
			}
		}
		else if ( parameterValue instanceof Blob blob ) {
			return new JsonPrimitive( Base64.getEncoder().encodeToString( blob.getBytes( 1, (int) blob.length() ) ) );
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
		return new WeaviateStatement( this );
	}

	@Override
	public PreparedStatement prepareStatement(String sql) throws SQLException {
		checkClosed();
		return new WeaviatePreparedStatement( this, sql );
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
		// todo (weaviate): figure out how to deal with auto-commit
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
	public void close() throws SQLException {
		if ( !closed ) {
			closed = true;
			try {
				client.close();
			}
			catch (Exception e) {
				throw new SQLException( "Failed to close the Weaviate client: " + e.getMessage(), e );
			}
		}
	}

	@Override
	public boolean isClosed() {
		return closed;
	}

	@Override
	public DatabaseMetaData getMetaData() throws SQLException {
		checkClosed();
		return new WeaviateDatabaseMetaData( this );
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
		// todo (weaviate): use this to configure database?
	}

	@Override
	public String getCatalog() throws SQLException {
		checkClosed();
		return "";
	}

	@Override
	public void setSchema(String schema) throws SQLException {
		checkClosed();
		// todo (weaviate): use this to configure database?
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
		return new WeaviateArray( typeName, elements );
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
		executor.execute( () -> {
			try {
				close();
			}
			catch (SQLException e) {
				// Ignore
			}
		} );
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
