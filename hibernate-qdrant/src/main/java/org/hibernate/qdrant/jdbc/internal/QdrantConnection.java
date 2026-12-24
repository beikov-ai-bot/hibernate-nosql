/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc.internal;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.ValueFactory;
import io.qdrant.client.grpc.Collections.CreateCollection;
import io.qdrant.client.grpc.Collections.Datatype;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.PayloadSchemaType;
import io.qdrant.client.grpc.Collections.SparseVectorConfig;
import io.qdrant.client.grpc.Collections.SparseVectorParams;
import io.qdrant.client.grpc.Collections.VectorParams;
import io.qdrant.client.grpc.Collections.VectorParamsMap;
import io.qdrant.client.grpc.Collections.VectorsConfig;
import io.qdrant.client.grpc.Common.Filter;
import io.qdrant.client.grpc.Common.PointId;
import io.qdrant.client.grpc.JsonWithInt.Value;
import io.qdrant.client.grpc.Points.CountPoints;
import io.qdrant.client.grpc.Points.DeletePoints;
import io.qdrant.client.grpc.Points.DenseVector;
import io.qdrant.client.grpc.Points.Direction;
import io.qdrant.client.grpc.Points.NamedVectors;
import io.qdrant.client.grpc.Points.OrderBy;
import io.qdrant.client.grpc.Points.PayloadIncludeSelector;
import io.qdrant.client.grpc.Points.PointStruct;
import io.qdrant.client.grpc.Points.PointVectors;
import io.qdrant.client.grpc.Points.PointsIdsList;
import io.qdrant.client.grpc.Points.PointsSelector;
import io.qdrant.client.grpc.Points.Query;
import io.qdrant.client.grpc.Points.QueryPoints;
import io.qdrant.client.grpc.Points.RetrievedPoint;
import io.qdrant.client.grpc.Points.ScoredPoint;
import io.qdrant.client.grpc.Points.ScrollPoints;
import io.qdrant.client.grpc.Points.ScrollResponse;
import io.qdrant.client.grpc.Points.UpdateMode;
import io.qdrant.client.grpc.Points.UpsertPoints;
import io.qdrant.client.grpc.Points.Vector;
import io.qdrant.client.grpc.Points.VectorInput;
import io.qdrant.client.grpc.Points.SparseVector;
import io.qdrant.client.grpc.Points.VectorOutput;
import io.qdrant.client.grpc.Points.Vectors;
import io.qdrant.client.grpc.Points.VectorsOutput;
import io.qdrant.client.grpc.Points.VectorsSelector;
import io.qdrant.client.grpc.Points.WithPayloadSelector;
import io.qdrant.client.grpc.Points.WithVectorsSelector;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.qdrant.jdbc.QdrantArrayValue;
import org.hibernate.qdrant.jdbc.QdrantBooleanValue;
import org.hibernate.qdrant.jdbc.QdrantNullValue;
import org.hibernate.qdrant.jdbc.QdrantNumberValue;
import org.hibernate.qdrant.jdbc.QdrantSparseVector;
import org.hibernate.qdrant.jdbc.QdrantOperator;
import org.hibernate.qdrant.jdbc.QdrantParameterValue;
import org.hibernate.qdrant.jdbc.QdrantStringValue;
import org.hibernate.qdrant.jdbc.QdrantValue;
import org.hibernate.qdrant.jdbc.AbstractQdrantAdd;
import org.hibernate.qdrant.jdbc.AbstractQdrantFilterableStatement;
import org.hibernate.qdrant.jdbc.AbstractQdrantQuery;
import org.hibernate.qdrant.jdbc.QdrantCreateCollection;
import org.hibernate.qdrant.jdbc.QdrantDelete;
import org.hibernate.qdrant.jdbc.QdrantDistanceFilter;
import org.hibernate.qdrant.jdbc.QdrantDropCollection;
import org.hibernate.qdrant.jdbc.QdrantGet;
import org.hibernate.qdrant.jdbc.QdrantQuery;
import org.hibernate.qdrant.jdbc.QdrantTruncateCollection;
import org.hibernate.qdrant.jdbc.QdrantUpdate;
import org.hibernate.qdrant.jdbc.QdrantUpsert;
import org.hibernate.sql.spi.StringBuilderSqlAppender;
import org.hibernate.type.descriptor.DateTimeUtils;
import org.hibernate.type.descriptor.java.PrimitiveByteArrayJavaType;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;

import static org.hibernate.qdrant.jdbc.QdrantJsonHelper.DISTANCE_FIELD_PREFIX;
import static org.hibernate.qdrant.jdbc.QdrantJsonHelper.ID_KEY;
import static org.hibernate.qdrant.jdbc.QdrantJsonHelper.VECTOR_FIELD_PREFIX;

/**
 * A JDBC connection that talks to Qdrant through the gRPC based {@link QdrantClient}.
 */
public class QdrantConnection implements Connection {

	private static final TimeZone GMT = TimeZone.getTimeZone( "GMT" );
	private static final int PAGE_SIZE = 512;

	final QdrantClient client;
	final String url;
	final String userName;
	private volatile boolean closed;

	// Qdrant can't tell an empty array from a payload key that is absent, which represents null,
	// so an empty array is stored as empty object instead, if this is enabled
	private final boolean emptyArrayAsObject;

	public QdrantConnection(QdrantClient client, String url, String userName) {
		this( client, url, userName, true );
	}

	public QdrantConnection(QdrantClient client, String url, String userName, boolean emptyArrayAsObject) {
		this.client = client;
		this.url = url;
		this.userName = userName;
		this.emptyArrayAsObject = emptyArrayAsObject;
	}

	// -------------- Requests

	private static class QdrantStatusException extends SQLException {
		final Status status;

		QdrantStatusException(Status status, Throwable cause) {
			super( "Qdrant request failed with status " + status.getCode() + ": " + status.getDescription(), cause );
			this.status = status;
		}

		boolean isNotFound() {
			return status.getCode() == Status.Code.NOT_FOUND;
		}

		boolean isCollectionNotFound() {
			return isNotFound() && status.getDescription() != null && status.getDescription().contains( "Collection" );
		}
	}

	private <T> T await(ListenableFuture<T> future) throws SQLException {
		try {
			return future.get();
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SQLException( "Qdrant request was interrupted", e );
		}
		catch (ExecutionException e) {
			final Throwable cause = e.getCause();
			if ( cause instanceof StatusRuntimeException statusException ) {
				throw new QdrantStatusException( statusException.getStatus(), cause );
			}
			throw new SQLException( "Qdrant request failed: " + cause.getMessage(), cause );
		}
		catch (RuntimeException e) {
			throw new SQLException( "Qdrant request failed: " + e.getMessage(), e );
		}
	}

	String serverVersion() throws SQLException {
		checkClosed();
		return await( client.healthCheckAsync() ).getVersion();
	}

	List<String> collectionNames() throws SQLException {
		checkClosed();
		return await( client.listCollectionsAsync() );
	}

	private static Datatype datatype(String datatype) throws SQLException {
		if ( datatype == null ) {
			return null;
		}
		return switch ( datatype ) {
			case "float32" -> Datatype.Float32;
			case "float16" -> Datatype.Float16;
			case "uint8" -> Datatype.Uint8;
			default -> throw new SQLException( "Unsupported vector datatype [" + datatype
					+ "], expected one of: float32, float16, uint8" );
		};
	}

	private static Distance distance(String metric) throws SQLException {
		return switch ( metric == null ? "cosine" : metric ) {
			case "cosine" -> Distance.Cosine;
			case "l2" -> Distance.Euclid;
			case "ip" -> Distance.Dot;
			case "l1" -> Distance.Manhattan;
			default -> throw new SQLException( "Unsupported metric [" + metric + "], expected one of: cosine, l2, ip, l1" );
		};
	}

	// -------------- Schema operations

	void createCollection(QdrantCreateCollection definition) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		final VectorParamsMap.Builder vectors = VectorParamsMap.newBuilder();
		if ( definition.getVectors() != null ) {
			for ( Map.Entry<String, QdrantCreateCollection.Vector> entry : definition.getVectors().entrySet() ) {
				final VectorParams.Builder vectorParams = VectorParams.newBuilder()
						.setSize( entry.getValue().size() )
						.setDistance( distance( entry.getValue().metric() ) );
				final Datatype datatype = datatype( entry.getValue().datatype() );
				if ( datatype != null ) {
					vectorParams.setDatatype( datatype );
				}
				vectors.putMap( entry.getKey(), vectorParams.build() );
			}
		}
		final CreateCollection.Builder createCollection = CreateCollection.newBuilder()
				.setCollectionName( collectionName )
				.setVectorsConfig( VectorsConfig.newBuilder().setParamsMap( vectors ) );
		if ( definition.getSparseVectors() != null && !definition.getSparseVectors().isEmpty() ) {
			final SparseVectorConfig.Builder sparseVectors = SparseVectorConfig.newBuilder();
			for ( String sparseVector : definition.getSparseVectors() ) {
				sparseVectors.putMap( sparseVector, SparseVectorParams.getDefaultInstance() );
			}
			createCollection.setSparseVectorsConfig( sparseVectors );
		}
		await( client.createCollectionAsync( createCollection.build() ) );
		if ( definition.getPayloadIndexes() != null ) {
			for ( Map.Entry<String, String> entry : definition.getPayloadIndexes().entrySet() ) {
				await( client.createPayloadIndexAsync(
						collectionName,
						entry.getKey(),
						payloadSchemaType( entry.getValue() ),
						null,
						true,
						null,
						null
				) );
			}
		}
	}

	private static PayloadSchemaType payloadSchemaType(String type) throws SQLException {
		return switch ( type ) {
			case "keyword" -> PayloadSchemaType.Keyword;
			case "integer" -> PayloadSchemaType.Integer;
			case "float" -> PayloadSchemaType.Float;
			case "bool" -> PayloadSchemaType.Bool;
			case "datetime" -> PayloadSchemaType.Datetime;
			case "uuid" -> PayloadSchemaType.Uuid;
			case "text" -> PayloadSchemaType.Text;
			case "geo" -> PayloadSchemaType.Geo;
			default -> throw new SQLException( "Unsupported payload index type [" + type
					+ "], expected one of: keyword, integer, float, bool, datetime, uuid, text, geo" );
		};
	}

	void dropCollection(QdrantDropCollection definition) throws SQLException {
		checkClosed();
		try {
			await( client.deleteCollectionAsync( definition.getCollection() ) );
		}
		catch (QdrantStatusException e) {
			if ( !e.isNotFound() ) {
				throw e;
			}
			// Dropping a collection that does not exist is not an error
		}
	}

	int truncateCollection(QdrantTruncateCollection definition) throws SQLException {
		checkClosed();
		deletePoints( definition.getCollection(), PointsSelector.newBuilder().setFilter( Filter.getDefaultInstance() ).build() );
		return 0;
	}

	// -------------- Data manipulation

	int executeAdd(AbstractQdrantAdd definition, List<Object[]> parameterValueSets) throws SQLException {
		checkClosed();
		final List<PointStruct> points = new ArrayList<>();
		for ( Object[] parameterValues : parameterValueSets ) {
			for ( Map<String, QdrantValue> record : definition.getRecords() ) {
				final PointStruct.Builder point = PointStruct.newBuilder();
				final NamedVectors.Builder vectors = NamedVectors.newBuilder();
				for ( Map.Entry<String, QdrantValue> entry : record.entrySet() ) {
					final String field = entry.getKey();
					final JsonElement value = resolve( entry.getValue(), parameterValues );
					if ( field.equals( ID_KEY ) ) {
						point.setId( QdrantFilters.toPointId( value ) );
					}
					else if ( field.startsWith( VECTOR_FIELD_PREFIX ) ) {
						// A point simply has no vector of that name, if the value is null
						if ( !QdrantFilters.isAbsent( value ) ) {
							final String vectorName = field.substring( VECTOR_FIELD_PREFIX.length() );
							vectors.putVectors( vectorName, toVector( vectorName, value ) );
						}
					}
					else if ( !QdrantFilters.isAbsent( value ) ) {
						// Qdrant removes a payload key that is set to null, so a null value is never stored,
						// which makes sure that there is only a single representation of null
						point.putPayload( field, toPayloadValue( value ) );
					}
				}
				if ( !point.hasId() ) {
					throw new SQLException( "No value for [" + ID_KEY
							+ "] in a record of the collection [" + definition.getCollection() + "] given" );
				}
				point.setVectors( Vectors.newBuilder().setVectors( vectors ) );
				points.add( point.build() );
			}
		}
		if ( points.isEmpty() ) {
			return 0;
		}
		final UpsertPoints.Builder request = UpsertPoints.newBuilder()
				.setCollectionName( definition.getCollection() )
				.setWait( true )
				.addAllPoints( points );
		if ( !( definition instanceof QdrantUpsert ) ) {
			// Don't replace a point that already exists
			request.setUpdateMode( UpdateMode.InsertOnly );
		}
		await( client.upsertAsync( request.build() ) );
		return points.size();
	}

	int executeUpdate(QdrantUpdate definition, Object[] parameterValues) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		int updateCount = 0;
		// The ids of the points to apply the records to, in case a record has no id
		List<PointId> targetIds = null;
		for ( Map<String, QdrantValue> record : definition.getRecords() ) {
			PointId id = null;
			final Map<String, Value> payload = new LinkedHashMap<>();
			final NamedVectors.Builder vectors = NamedVectors.newBuilder();
			final List<String> removedVectors = new ArrayList<>();
			for ( Map.Entry<String, QdrantValue> entry : record.entrySet() ) {
				final String field = entry.getKey();
				final JsonElement value = resolve( entry.getValue(), parameterValues );
				if ( field.equals( ID_KEY ) ) {
					id = QdrantFilters.toPointId( value );
				}
				else if ( !field.startsWith( VECTOR_FIELD_PREFIX ) ) {
					payload.put( field, toPayloadValue( value ) );
				}
				else if ( QdrantFilters.isAbsent( value ) ) {
					removedVectors.add( field.substring( VECTOR_FIELD_PREFIX.length() ) );
				}
				else {
					final String vectorName = field.substring( VECTOR_FIELD_PREFIX.length() );
					vectors.putVectors( vectorName, toVector( vectorName, value ) );
				}
			}
			List<PointId> pointIds;
			if ( id != null ) {
				pointIds = List.of( id );
			}
			else {
				if ( targetIds == null ) {
					final List<PointId> ids = resolveIds( definition.getIds(), parameterValues );
					final JsonElement where = resolveWhere( definition, parameterValues );
					if ( ids != null && ids.size() == 1 && where == null ) {
						// Qdrant rejects the update of a point that does not exist, so there is no need to select it
						targetIds = ids;
					}
					else {
						// Qdrant does not report the number of affected points, and the operations of an update
						// must apply to the same points, so select the ids of the matching points first
						final Filter filter = QdrantFilters.toFilter( where, ids );
						targetIds = filter == null ? List.of() : fetchIds( collectionName, filter );
					}
				}
				pointIds = targetIds;
			}
			for ( int start = 0; start < pointIds.size(); start += ID_BATCH_SIZE ) {
				List<PointId> batch = pointIds.subList( start, Math.min( start + ID_BATCH_SIZE, pointIds.size() ) );
				if ( !payload.isEmpty() ) {
					batch = applyToExisting( collectionName, batch, existing -> await(
							client.setPayloadAsync( collectionName, payload, idSelector( existing ), true, null, null )
					) );
				}
				if ( !removedVectors.isEmpty() && !batch.isEmpty() ) {
					batch = applyToExisting( collectionName, batch, existing -> await(
							client.deleteVectorsAsync( collectionName, removedVectors, idSelector( existing ), true, null, null )
					) );
				}
				if ( vectors.getVectorsCount() != 0 && !batch.isEmpty() ) {
					final Vectors pointVectors = Vectors.newBuilder().setVectors( vectors ).build();
					batch = applyToExisting( collectionName, batch, existing -> {
						final List<PointVectors> points = new ArrayList<>( existing.size() );
						for ( PointId pointId : existing ) {
							points.add( PointVectors.newBuilder().setId( pointId ).setVectors( pointVectors ).build() );
						}
						await( client.updateVectorsAsync( collectionName, points, true, null, null ) );
					} );
				}
				updateCount += batch.size();
			}
		}
		return updateCount;
	}

	// The number of ids that a single request refers to
	private static final int ID_BATCH_SIZE = 1024;

	private interface IdOperation {
		void apply(List<PointId> ids) throws SQLException;
	}

	/**
	 * Applies the operation to the points with the given ids and returns the ids of the points that exist.
	 * Qdrant applies an operation to the points that exist and reports if a point does not exist.
	 */
	private List<PointId> applyToExisting(String collectionName, List<PointId> ids, IdOperation operation)
			throws SQLException {
		try {
			operation.apply( ids );
			return ids;
		}
		catch (QdrantStatusException e) {
			if ( !e.isNotFound() || e.isCollectionNotFound() ) {
				throw e;
			}
			// A point was deleted in the meantime, or the single point of an update does not exist
			return ids.size() == 1 ? List.of() : fetchIds( collectionName, QdrantFilters.toFilter( null, ids ) );
		}
	}

	int executeDelete(QdrantDelete definition, Object[] parameterValues) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		final Filter filter = QdrantFilters.toFilter(
				resolveWhere( definition, parameterValues ),
				resolveIds( definition.getIds(), parameterValues )
		);
		if ( filter == null ) {
			return 0;
		}
		// Qdrant does not report the number of deleted points, so select the ids of the matching points first.
		// This is also done for a delete by id, so that the removal of a point that does not exist is noticed
		final List<PointId> pointIds = fetchIds( collectionName, filter );
		for ( int start = 0; start < pointIds.size(); start += ID_BATCH_SIZE ) {
			deletePoints(
					collectionName,
					idSelector( pointIds.subList( start, Math.min( start + ID_BATCH_SIZE, pointIds.size() ) ) )
			);
		}
		return pointIds.size();
	}

	private void deletePoints(String collectionName, PointsSelector selector) throws SQLException {
		await( client.deleteAsync(
				DeletePoints.newBuilder()
						.setCollectionName( collectionName )
						.setWait( true )
						.setPoints( selector )
						.build()
		) );
	}

	private static PointsSelector idSelector(List<PointId> ids) {
		return PointsSelector.newBuilder().setPoints( PointsIdsList.newBuilder().addAllIds( ids ) ).build();
	}

	private long count(String collectionName, Filter filter) throws SQLException {
		return await( client.countAsync(
				CountPoints.newBuilder()
						.setCollectionName( collectionName )
						.setFilter( filter )
						.setExact( true )
						.build()
		) );
	}

	private List<PointId> fetchIds(String collectionName, Filter filter) throws SQLException {
		final List<PointId> result = new ArrayList<>();
		scroll(
				collectionName,
				filter,
				WithPayloadSelector.newBuilder().setEnable( false ).build(),
				WithVectorsSelector.newBuilder().setEnable( false ).build(),
				0,
				null,
				point -> result.add( point.getId() )
		);
		return result;
	}

	private interface PointConsumer {
		void accept(RetrievedPoint point) throws SQLException;
	}

	/**
	 * Passes the points that match the filter to the consumer, which are fetched page by page.
	 */
	private void scroll(
			String collectionName,
			Filter filter,
			WithPayloadSelector withPayload,
			WithVectorsSelector withVectors,
			long offset,
			Long limit,
			PointConsumer consumer) throws SQLException {
		long skipped = 0;
		long consumed = 0;
		PointId nextPage = null;
		while ( limit == null || consumed < limit ) {
			final ScrollPoints.Builder request = ScrollPoints.newBuilder()
					.setCollectionName( collectionName )
					.setFilter( filter )
					.setLimit( PAGE_SIZE )
					.setWithPayload( withPayload )
					.setWithVectors( withVectors );
			if ( nextPage != null ) {
				request.setOffset( nextPage );
			}
			final ScrollResponse response = await( client.scrollAsync( request.build() ) );
			for ( RetrievedPoint point : response.getResultList() ) {
				if ( skipped < offset ) {
					skipped++;
				}
				else if ( limit == null || consumed < limit ) {
					consumer.accept( point );
					consumed++;
				}
			}
			if ( !response.hasNextPageOffset() ) {
				return;
			}
			nextPage = response.getNextPageOffset();
		}
	}

	// -------------- Queries

	/**
	 * The result of a query, with one value per field for every row.
	 */
	record QueryResult(List<String> fields, List<Object[]> rows) {
	}

	/**
	 * A point of a result, regardless of the kind of request that produced it.
	 */
	private record ResultPoint(PointId id, Map<String, Value> payload, VectorsOutput vectors, Float score) {
	}

	QueryResult executeGet(QdrantGet definition, Object[] parameterValues) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		final List<PointId> ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		final Filter filter = QdrantFilters.toFilter( where, ids );
		if ( definition.isCount() ) {
			final long count = filter == null ? 0 : count( collectionName, filter );
			return new QueryResult( countFields( definition ), List.<Object[]>of( new Object[] { count } ) );
		}
		final List<ResultPoint> points = new ArrayList<>();
		final long offset = definition.getOffset() == null ? 0 : definition.getOffset();
		final Long limit = definition.getLimit();
		if ( filter == null || limit != null && limit == 0 ) {
			// Nothing can match
		}
		else if ( definition.getOrderBy() != null ) {
			// Qdrant requires the amount of points to return, so request all matching points if there is no limit
			final long resultCount = limit != null ? limit : count( collectionName, filter );
			if ( resultCount != 0 ) {
				final QueryPoints.Builder request = QueryPoints.newBuilder()
						.setCollectionName( collectionName )
						.setFilter( filter )
						.setQuery( Query.newBuilder().setOrderBy(
								OrderBy.newBuilder()
										.setKey( definition.getOrderBy() )
										.setDirection( definition.isDescending() ? Direction.Desc : Direction.Asc )
						) )
						.setLimit( resultCount )
						.setOffset( offset )
						.setWithPayload( withPayload( definition ) )
						.setWithVectors( withVectors( definition ) );
				for ( ScoredPoint point : await( client.queryAsync( request.build() ) ) ) {
					points.add( new ResultPoint( point.getId(), point.getPayloadMap(), point.getVectors(), null ) );
				}
			}
		}
		else if ( ids != null && where == null ) {
			final List<RetrievedPoint> retrievedPoints = await( client.retrieveAsync(
					collectionName,
					ids,
					withPayload( definition ),
					withVectors( definition ),
					null
			) );
			for ( int i = (int) Math.min( offset, retrievedPoints.size() ); i < retrievedPoints.size(); i++ ) {
				if ( limit != null && points.size() >= limit ) {
					break;
				}
				final RetrievedPoint point = retrievedPoints.get( i );
				points.add( new ResultPoint( point.getId(), point.getPayloadMap(), point.getVectors(), null ) );
			}
		}
		else {
			scroll(
					collectionName,
					filter,
					withPayload( definition ),
					withVectors( definition ),
					offset,
					limit,
					point -> points.add( new ResultPoint( point.getId(), point.getPayloadMap(), point.getVectors(), null ) )
			);
		}
		return toResult( definition, points, 0, null, parameterValues );
	}

	QueryResult executeQuery(QdrantQuery definition, Object[] parameterValues) throws SQLException {
		checkClosed();
		final String collectionName = definition.getCollection();
		final List<PointId> ids = resolveIds( definition.getIds(), parameterValues );
		final JsonElement where = resolveWhere( definition, parameterValues );
		final JsonElement queryVector = resolve( definition.getQueryVector(), parameterValues );
		if ( !queryVector.isJsonArray() && toSparseVector( queryVector ) == null ) {
			throw new SQLException( "A nearest neighbor search requires a query vector" );
		}
		final Filter filter = QdrantFilters.toFilter( where, ids );
		final long offset = definition.getOffset() == null ? 0 : definition.getOffset();
		final List<ResultPoint> points = new ArrayList<>();
		if ( filter != null ) {
			final List<QdrantDistanceFilter> distanceFilters = definition.getDistanceFilters();
			boolean prefixFilter = true;
			Float scoreThreshold = null;
			if ( distanceFilters != null ) {
				final DistanceFunction distanceFunction = DistanceFunction.of( definition.getDistanceFunction() );
				for ( QdrantDistanceFilter distanceFilter : distanceFilters ) {
					if ( distanceFunction.isPrefixFilter( distanceFilter.operator() ) ) {
						final JsonElement value = resolve( distanceFilter.value(), parameterValues );
						if ( scoreThreshold == null && !QdrantFilters.isAbsent( value ) ) {
							scoreThreshold = distanceFunction.scoreThreshold( value.getAsDouble() );
						}
					}
					else {
						prefixFilter = false;
					}
				}
			}
			// Qdrant requires the amount of nearest neighbors to return. A distance restriction is applied
			// by the driver, so in order to consider all points, as many as there are matching points are requested
			final long resultCount = definition.getLimit() != null && prefixFilter
					? definition.getLimit() + offset
					: count( collectionName, filter );
			if ( resultCount != 0 ) {
				final QueryPoints.Builder request = QueryPoints.newBuilder()
						.setCollectionName( collectionName )
						.setFilter( filter )
						.setQuery( Query.newBuilder().setNearest( toVectorInput( queryVector ) ) )
						.setLimit( resultCount )
						.setWithPayload( withPayload( definition ) )
						.setWithVectors( withVectors( definition ) );
				if ( definition.getUsing() != null && !definition.getUsing().isEmpty() ) {
					request.setUsing( definition.getUsing() );
				}
				if ( scoreThreshold != null ) {
					request.setScoreThreshold( scoreThreshold );
				}
				for ( ScoredPoint point : await( client.queryAsync( request.build() ) ) ) {
					points.add( new ResultPoint( point.getId(), point.getPayloadMap(), point.getVectors(), point.getScore() ) );
				}
			}
		}
		return toResult( definition, points, offset, definition.getLimit(), parameterValues );
	}

	private static List<String> countFields(AbstractQdrantQuery definition) {
		return definition.getFields() == null || definition.getFields().isEmpty()
				? List.of( "count" )
				: definition.fieldLabels();
	}

	private static boolean isPayloadField(String field) {
		return !field.equals( ID_KEY ) && !field.startsWith( DISTANCE_FIELD_PREFIX ) && !field.startsWith( VECTOR_FIELD_PREFIX );
	}

	private static WithPayloadSelector withPayload(AbstractQdrantQuery definition) {
		if ( definition.getFields() == null ) {
			return WithPayloadSelector.newBuilder().setEnable( true ).build();
		}
		final PayloadIncludeSelector.Builder include = PayloadIncludeSelector.newBuilder();
		for ( String field : definition.fieldNames() ) {
			if ( isPayloadField( field ) ) {
				include.addFields( field );
			}
		}
		return include.getFieldsCount() == 0
				? WithPayloadSelector.newBuilder().setEnable( false ).build()
				: WithPayloadSelector.newBuilder().setInclude( include ).build();
	}

	private static WithVectorsSelector withVectors(AbstractQdrantQuery definition) {
		if ( definition.getFields() == null ) {
			return WithVectorsSelector.newBuilder().setEnable( true ).build();
		}
		final VectorsSelector.Builder include = VectorsSelector.newBuilder();
		for ( String field : definition.fieldNames() ) {
			if ( field.startsWith( VECTOR_FIELD_PREFIX ) ) {
				include.addNames( field.substring( VECTOR_FIELD_PREFIX.length() ) );
			}
		}
		return include.getNamesCount() == 0
				? WithVectorsSelector.newBuilder().setEnable( false ).build()
				: WithVectorsSelector.newBuilder().setInclude( include ).build();
	}

	private QueryResult toResult(
			AbstractQdrantQuery definition,
			List<ResultPoint> points,
			long offset,
			Long limit,
			Object[] parameterValues) throws SQLException {
		// The fields, and the labels of the columns that they produce
		final List<String> fields;
		final List<String> labels;
		if ( definition.getFields() == null ) {
			// Without fields, expose everything that was returned
			final TreeSet<String> payloadKeys = new TreeSet<>();
			final TreeSet<String> vectorNames = new TreeSet<>();
			for ( ResultPoint point : points ) {
				payloadKeys.addAll( point.payload().keySet() );
				if ( point.vectors() != null && point.vectors().hasVectors() ) {
					vectorNames.addAll( point.vectors().getVectors().getVectorsMap().keySet() );
				}
			}
			fields = new ArrayList<>( payloadKeys.size() + vectorNames.size() + 1 );
			fields.add( ID_KEY );
			fields.addAll( payloadKeys );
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
		// The name of the vector or the payload key that a field refers to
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
				fieldKinds[j] = PAYLOAD_FIELD;
				fieldNames[j] = field;
			}
		}
		final QdrantQuery search = definition instanceof QdrantQuery query ? query : null;
		final List<QdrantDistanceFilter> distanceFilters = search == null ? null : search.getDistanceFilters();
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
				if ( QdrantFilters.isAbsent( value ) ) {
					// A comparison with null is never true
					return new QueryResult( labels, List.of() );
				}
				distanceFilterValues[i] = value.getAsDouble();
			}
		}
		final List<Object[]> rows = new ArrayList<>( points.size() );
		long skipped = 0;
		for ( ResultPoint point : points ) {
			if ( distanceFilters != null && !matches(
					filterDistanceFunction.distance( point.score() ),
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
						row[j] = toJavaId( point.id() );
						break;
					case DISTANCE_FIELD:
						row[j] = fieldDistanceFunctions[j].distance( point.score() );
						break;
					case VECTOR_FIELD:
						row[j] = toVectorValue( point.vectors(), fieldNames[j] );
						break;
					default:
						row[j] = toJavaPayloadValue( point.payload().get( fieldNames[j] ) );
						break;
				}
			}
			rows.add( row );
		}
		return new QueryResult( labels, rows );
	}

	private static boolean matches(
			Double distance,
			List<QdrantDistanceFilter> distanceFilters,
			double[] distanceFilterValues) throws SQLException {
		if ( distance == null ) {
			return false;
		}
		for ( int i = 0; i < distanceFilterValues.length; i++ ) {
			// Qdrant computes distances with 32-bit floats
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

	private static final int PAYLOAD_FIELD = 0;
	private static final int ID_FIELD = 1;
	private static final int DISTANCE_FIELD = 2;
	private static final int VECTOR_FIELD = 3;

	/**
	 * Converts the score as returned by Qdrant to the value of a distance function.
	 * Qdrant returns the similarity for the cosine and the dot metric, and the distance for the other metrics.
	 */
	private enum DistanceFunction {
		COSINE,
		// The score is the distance
		RAW,
		EUCLIDEAN_SQUARED,
		INNER_PRODUCT,
		NEGATIVE_INNER_PRODUCT;

		static DistanceFunction of(String distanceFunction) throws SQLException {
			return switch ( distanceFunction ) {
				case "cosine_distance" -> COSINE;
				case "euclidean_distance", "l1_distance" -> RAW;
				case "euclidean_squared_distance" -> EUCLIDEAN_SQUARED;
				case "inner_product" -> INNER_PRODUCT;
				case "negative_inner_product" -> NEGATIVE_INNER_PRODUCT;
				default -> throw new SQLException( "Unsupported distance function: " + distanceFunction );
			};
		}

		Double distance(Float score) {
			if ( score == null ) {
				return null;
			}
			final double rawScore = score;
			return switch ( this ) {
				case COSINE -> 1D - rawScore;
				case RAW, INNER_PRODUCT -> rawScore;
				case EUCLIDEAN_SQUARED -> rawScore * rawScore;
				case NEGATIVE_INNER_PRODUCT -> -rawScore;
			};
		}

		/**
		 * Whether a filter with the operator only cuts off the far end of the result, which Qdrant returns
		 * ordered from the nearest to the farthest point, so that it can safely be applied on the nearest N points.
		 */
		boolean isPrefixFilter(QdrantOperator operator) {
			return this == INNER_PRODUCT
					? operator == QdrantOperator.GT || operator == QdrantOperator.GTE
					: operator == QdrantOperator.LT || operator == QdrantOperator.LTE;
		}

		/**
		 * Converts the bound of a prefix filter to a score threshold, which is slightly relaxed to account for
		 * the limited precision of the conversion, since the driver applies the exact restriction on the result.
		 */
		float scoreThreshold(double distance) {
			final double score = switch ( this ) {
				case COSINE -> 1D - distance;
				case RAW, INNER_PRODUCT -> distance;
				case EUCLIDEAN_SQUARED -> Math.sqrt( Math.max( distance, 0D ) );
				case NEGATIVE_INNER_PRODUCT -> -distance;
			};
			// A higher score is better for a similarity, a lower score is better for a distance
			final boolean similarity = this == COSINE || this == INNER_PRODUCT || this == NEGATIVE_INNER_PRODUCT;
			final float tolerance = Math.max( Math.abs( (float) score ) * 1e-5f, 1e-6f );
			return similarity ? (float) score - tolerance : (float) score + tolerance;
		}
	}

	// -------------- Value conversion

	private static Object toJavaId(PointId id) {
		return id.hasNum() ? (Object) id.getNum() : id.getUuid();
	}

	/**
	 * Returns a <code>float[]</code> for a dense vector and a {@link QdrantSparseVector} for a sparse vector.
	 */
	private static Object toVectorValue(VectorsOutput vectors, String name) {
		if ( vectors == null ) {
			return null;
		}
		final VectorOutput vector;
		if ( vectors.hasVectors() ) {
			vector = vectors.getVectors().getVectorsMap().get( name );
		}
		else if ( vectors.hasVector() && name.isEmpty() ) {
			vector = vectors.getVector();
		}
		else {
			vector = null;
		}
		if ( vector == null ) {
			return null;
		}
		if ( vector.hasSparse() ) {
			final SparseVector sparse = vector.getSparse();
			final int[] indices = new int[sparse.getIndicesCount()];
			final float[] values = new float[sparse.getValuesCount()];
			for ( int i = 0; i < indices.length; i++ ) {
				indices[i] = sparse.getIndices( i );
				values[i] = sparse.getValues( i );
			}
			return new QdrantSparseVector( indices, values );
		}
		@SuppressWarnings("deprecation")
		final List<Float> data = vector.hasDense() ? vector.getDense().getDataList() : vector.getDataList();
		final float[] floats = new float[data.size()];
		for ( int i = 0; i < floats.length; i++ ) {
			floats[i] = data.get( i );
		}
		return floats;
	}

	/**
	 * Converts the value of a payload entry for storing it, which is where an empty array becomes an empty object,
	 * since a condition on a payload key treats an empty array like a key that is absent.
	 */
	private Value toPayloadValue(JsonElement json) {
		return emptyArrayAsObject && json instanceof JsonArray array && array.isEmpty()
				? EMPTY_OBJECT
				: toValue( json );
	}

	private Object toJavaPayloadValue(Value value) {
		return emptyArrayAsObject && value != null && value.hasStructValue() && value.getStructValue().getFieldsCount() == 0
				? new Object[0]
				: toJavaValue( value );
	}

	private static final Value EMPTY_OBJECT = ValueFactory.value( Map.of() );

	private static Object toJavaValue(Value value) {
		if ( value == null ) {
			return null;
		}
		return switch ( value.getKindCase() ) {
			case INTEGER_VALUE -> value.getIntegerValue();
			case DOUBLE_VALUE -> value.getDoubleValue();
			case STRING_VALUE -> value.getStringValue();
			case BOOL_VALUE -> value.getBoolValue();
			case LIST_VALUE -> {
				final Object[] values = new Object[value.getListValue().getValuesCount()];
				for ( int i = 0; i < values.length; i++ ) {
					values[i] = toJavaValue( value.getListValue().getValues( i ) );
				}
				yield values;
			}
			case STRUCT_VALUE -> QdrantJsonHelper.toJson( toJsonElement( value ) );
			default -> null;
		};
	}

	private static JsonElement toJsonElement(Value value) {
		return switch ( value.getKindCase() ) {
			case INTEGER_VALUE -> new JsonPrimitive( value.getIntegerValue() );
			case DOUBLE_VALUE -> new JsonPrimitive( value.getDoubleValue() );
			case STRING_VALUE -> new JsonPrimitive( value.getStringValue() );
			case BOOL_VALUE -> new JsonPrimitive( value.getBoolValue() );
			case LIST_VALUE -> {
				final JsonArray array = new JsonArray( value.getListValue().getValuesCount() );
				for ( Value element : value.getListValue().getValuesList() ) {
					array.add( toJsonElement( element ) );
				}
				yield array;
			}
			case STRUCT_VALUE -> {
				final JsonObject object = new JsonObject();
				value.getStructValue().getFieldsMap().forEach( (key, field) -> object.add( key, toJsonElement( field ) ) );
				yield object;
			}
			default -> JsonNull.INSTANCE;
		};
	}

	private static Value toValue(JsonElement json) {
		if ( QdrantFilters.isAbsent( json ) ) {
			return ValueFactory.nullValue();
		}
		else if ( json instanceof JsonPrimitive primitive ) {
			if ( primitive.isString() ) {
				return ValueFactory.value( primitive.getAsString() );
			}
			else if ( primitive.isBoolean() ) {
				return ValueFactory.value( primitive.getAsBoolean() );
			}
			return QdrantFilters.isIntegral( primitive )
					? ValueFactory.value( primitive.getAsLong() )
					: ValueFactory.value( primitive.getAsDouble() );
		}
		else if ( json instanceof JsonArray array ) {
			final List<Value> values = new ArrayList<>( array.size() );
			for ( JsonElement element : array ) {
				values.add( toValue( element ) );
			}
			return ValueFactory.list( values );
		}
		final Map<String, Value> fields = new LinkedHashMap<>();
		for ( Map.Entry<String, JsonElement> entry : json.getAsJsonObject().entrySet() ) {
			fields.put( entry.getKey(), toValue( entry.getValue() ) );
		}
		return ValueFactory.value( fields );
	}

	private static DenseVector toDenseVector(String name, JsonElement json) throws SQLException {
		if ( !( json instanceof JsonArray array ) ) {
			throw new SQLException( "Expected an array of numbers for the vector [" + name + "], but got: " + json );
		}
		final DenseVector.Builder vector = DenseVector.newBuilder();
		for ( JsonElement element : array ) {
			vector.addData( element.getAsFloat() );
		}
		return vector.build();
	}

	/**
	 * Returns the sparse vector that the JSON represents i.e. an object with indices and values,
	 * or <code>null</code> if it represents something else.
	 */
	private static SparseVector toSparseVector(JsonElement json) {
		if ( json instanceof JsonObject object && object.get( "indices" ) instanceof JsonArray indices
				&& object.get( "values" ) instanceof JsonArray values && indices.size() == values.size() ) {
			final SparseVector.Builder vector = SparseVector.newBuilder();
			for ( int i = 0; i < indices.size(); i++ ) {
				vector.addIndices( indices.get( i ).getAsInt() );
				vector.addValues( values.get( i ).getAsFloat() );
			}
			return vector.build();
		}
		return null;
	}

	private static Vector toVector(String name, JsonElement json) throws SQLException {
		final SparseVector sparseVector = toSparseVector( json );
		return sparseVector != null
				? Vector.newBuilder().setSparse( sparseVector ).build()
				: Vector.newBuilder().setDense( toDenseVector( name, json ) ).build();
	}

	private static VectorInput toVectorInput(JsonElement json) throws SQLException {
		final SparseVector sparseVector = toSparseVector( json );
		return sparseVector != null
				? VectorInput.newBuilder().setSparse( sparseVector ).build()
				: VectorInput.newBuilder().setDense( toDenseVector( "query vector", json ) ).build();
	}

	// -------------- Parameter resolution

	private List<PointId> resolveIds(List<QdrantValue> ids, Object[] parameterValues) throws SQLException {
		if ( ids == null ) {
			return null;
		}
		final JsonArray values = new JsonArray( ids.size() );
		for ( QdrantValue id : ids ) {
			values.add( resolve( id, parameterValues ) );
		}
		return QdrantFilters.toPointIds( values );
	}

	/**
	 * Converts the value to JSON, replacing parameter markers with the bound values.
	 */
	private JsonElement resolve(QdrantValue value, Object[] parameterValues) throws SQLException {
		if ( value == null || value instanceof QdrantNullValue ) {
			return JsonNull.INSTANCE;
		}
		else if ( value instanceof QdrantParameterValue parameter ) {
			final int index = parameter.index();
			if ( index < 0 || index >= parameterValues.length ) {
				throw new SQLException( "No value bound for parameter with index: " + index );
			}
			return toJson( parameterValues[index] );
		}
		else if ( value instanceof QdrantArrayValue array ) {
			final JsonArray result = new JsonArray( array.elements().size() );
			for ( QdrantValue element : array.elements() ) {
				result.add( resolve( element, parameterValues ) );
			}
			return result;
		}
		else if ( value instanceof QdrantStringValue string ) {
			return new JsonPrimitive( string.value() );
		}
		else if ( value instanceof QdrantNumberValue number ) {
			return new JsonPrimitive( number.value() );
		}
		else {
			return new JsonPrimitive( ( (QdrantBooleanValue) value ).value() );
		}
	}

	/**
	 * Parses the filter of the statement and replaces the parameter markers with the bound values.
	 */
	private JsonElement resolveWhere(AbstractQdrantFilterableStatement definition, Object[] parameterValues) throws SQLException {
		final String where = definition.getWhere();
		if ( where == null ) {
			return null;
		}
		final JsonElement filter;
		try {
			filter = QdrantJsonHelper.parse( where );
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
					&& ( object.has( QdrantJsonHelper.PARAMETER_KEY ) || object.has( QdrantJsonHelper.NULL_KEY ) ) ) {
				try {
					return resolve( QdrantJsonHelper.parseValue( object.toString() ), parameterValues );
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
			// Binary data has no native representation, so binary data is stored as hex encoded string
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
		else if ( parameterValue instanceof QdrantSparseVector sparseVector ) {
			final JsonArray indices = new JsonArray( sparseVector.indices().length );
			for ( int index : sparseVector.indices() ) {
				indices.add( new JsonPrimitive( index ) );
			}
			final JsonArray values = new JsonArray( sparseVector.values().length );
			for ( float value : sparseVector.values() ) {
				values.add( new JsonPrimitive( value ) );
			}
			final JsonObject json = new JsonObject();
			json.add( "indices", indices );
			json.add( "values", values );
			return json;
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
		return new QdrantStatement( this );
	}

	@Override
	public PreparedStatement prepareStatement(String sql) throws SQLException {
		checkClosed();
		return new QdrantPreparedStatement( this, sql );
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
		// todo (qdrant): figure out how to deal with auto-commit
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
		if ( !closed ) {
			closed = true;
			client.close();
		}
	}

	@Override
	public boolean isClosed() {
		return closed;
	}

	@Override
	public DatabaseMetaData getMetaData() throws SQLException {
		checkClosed();
		return new QdrantDatabaseMetaData( this );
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
		// todo (qdrant): use this to configure database?
	}

	@Override
	public String getCatalog() throws SQLException {
		checkClosed();
		return "";
	}

	@Override
	public void setSchema(String schema) throws SQLException {
		checkClosed();
		// todo (qdrant): use this to configure database?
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
		return new QdrantArray( typeName, elements );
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
