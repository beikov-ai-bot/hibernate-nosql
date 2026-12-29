/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.hibernate.pinecone.jdbc.PineconeCreateIndex;
import org.hibernate.pinecone.jdbc.internal.PineconeConnection.IndexInfo;

import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Implements the operations on top of the Vectors API of Pinecone, which is the API of the legacy vector indexes.
 * <p>
 * The Vectors API can only select records by id or through a query for the nearest neighbors of a vector,
 * can only merge metadata on update and does not report how many records a request affected.
 * So a filter is applied through a query with a placeholder vector, and an update or a delete first determines
 * the records that it affects, which is not atomic.
 */
final class PineconeVectorsProtocol extends PineconeProtocol {

	private static final int UPSERT_BATCH_SIZE = 200;
	private static final int DELETE_BATCH_SIZE = 1000;
	private static final int LIST_PAGE_SIZE = 100;
	// The ids of a fetch are part of the URL
	private static final int FETCH_URL_LENGTH = 4000;

	PineconeVectorsProtocol(PineconeConnection connection) {
		super( connection );
	}

	@Override
	void createIndex(PineconeCreateIndex definition) throws SQLException {
		if ( definition.getSparseField() != null || definition.getDimension() == null ) {
			throw sparseVectorsNotSupported();
		}
		if ( !connection.usesLegacyIndexDescription() ) {
			// An index for the Vectors API is created through a schema with a reserved name for the vector
			final JsonObject values = new JsonObject();
			values.addProperty( "type", "dense_vector" );
			values.addProperty( "dimension", definition.getDimension() );
			values.addProperty( "metric", definition.getMetric() );
			final JsonObject fields = new JsonObject();
			fields.add( "_values", values );
			connection.controlRequest( "POST", "/indexes", connection.schemaIndex( definition.getIndex(), fields ), connection.apiVersion );
			return;
		}
		final JsonObject serverless = new JsonObject();
		serverless.addProperty( "cloud", connection.cloud );
		serverless.addProperty( "region", connection.region );
		final JsonObject spec = new JsonObject();
		spec.add( "serverless", serverless );
		final JsonObject body = new JsonObject();
		body.addProperty( "name", definition.getIndex() );
		body.addProperty( "dimension", definition.getDimension() );
		body.addProperty( "metric", definition.getMetric() );
		body.addProperty( "vector_type", "dense" );
		body.add( "spec", spec );
		connection.controlRequest( "POST", "/indexes", body, connection.apiVersion );
	}

	private static SQLException sparseVectorsNotSupported() {
		return new SQLFeatureNotSupportedException( "The driver only supports sparse vectors with the Documents API "
				+ "of Pinecone, which the URL parameter api=documents selects" );
	}

	private JsonObject namespaced() {
		final JsonObject body = new JsonObject();
		body.addProperty( "namespace", connection.namespace );
		return body;
	}

	@Override
	void upsert(IndexInfo index, List<PineconeRecord> records) throws SQLException {
		for ( int start = 0; start < records.size(); start += UPSERT_BATCH_SIZE ) {
			final JsonArray vectors = new JsonArray();
			for ( PineconeRecord record : records.subList( start, Math.min( records.size(), start + UPSERT_BATCH_SIZE ) ) ) {
				final JsonObject vector = new JsonObject();
				vector.addProperty( "id", record.id );
				vector.add( "values", record.values );
				if ( record.metadata != null && !record.metadata.isEmpty() ) {
					vector.add( "metadata", record.metadata );
				}
				vectors.add( vector );
			}
			final JsonObject body = namespaced();
			body.add( "vectors", vectors );
			connection.dataRequest( index, "POST", "/vectors/upsert", body );
		}
	}

	@Override
	int update(IndexInfo index, PineconeRecord changes, List<String> ids, JsonElement where) throws SQLException {
		// The update operation of the Vectors API can't remove a metadata key and silently ignores an id
		// that does not exist, so the records are read, changed and stored again
		final List<PineconeRecord> records = find( index, ids, where, true, true );
		for ( PineconeRecord record : records ) {
			if ( changes.values != null ) {
				record.values = changes.values;
			}
			if ( changes.metadata != null ) {
				if ( record.metadata == null ) {
					record.metadata = new JsonObject();
				}
				for ( Map.Entry<String, JsonElement> entry : changes.metadata.entrySet() ) {
					if ( entry.getValue().isJsonNull() ) {
						record.metadata.remove( entry.getKey() );
					}
					else {
						record.metadata.add( entry.getKey(), entry.getValue() );
					}
				}
			}
		}
		upsert( index, records );
		return records.size();
	}

	@Override
	int delete(IndexInfo index, List<String> ids, JsonElement where) throws SQLException {
		if ( ids == null && where == null ) {
			final long count = count( index, null, null );
			truncate( index );
			return (int) Math.min( count, Integer.MAX_VALUE );
		}
		if ( connection.nativeDeleteByFilter && ids == null ) {
			final JsonObject body = namespaced();
			body.add( "filter", where );
			connection.dataRequest( index, "POST", "/vectors/delete", body );
			// Pinecone does not report how many records it deleted
			return Statement.SUCCESS_NO_INFO;
		}
		// The delete operation does not report how many records were deleted, and Pinecone Local
		// can't delete by filter, so the records to delete are determined first
		final List<PineconeRecord> records = find( index, ids, where, false, false );
		for ( int start = 0; start < records.size(); start += DELETE_BATCH_SIZE ) {
			final JsonArray batch = new JsonArray();
			for ( PineconeRecord record : records.subList( start, Math.min( records.size(), start + DELETE_BATCH_SIZE ) ) ) {
				batch.add( record.id );
			}
			final JsonObject body = namespaced();
			body.add( "ids", batch );
			connection.dataRequest( index, "POST", "/vectors/delete", body );
		}
		return records.size();
	}

	@Override
	void truncate(IndexInfo index) throws SQLException {
		final JsonObject body = namespaced();
		body.addProperty( "deleteAll", true );
		try {
			connection.dataRequest( index, "POST", "/vectors/delete", body );
		}
		catch (PineconeConnection.PineconeHttpException e) {
			if ( e.statusCode != 404 ) {
				throw e;
			}
			// A namespace only exists once it contains a record
		}
	}

	@Override
	List<PineconeRecord> find(
			IndexInfo index,
			List<String> ids,
			JsonElement where,
			boolean includeValues,
			boolean includeMetadata) throws SQLException {
		if ( where != null ) {
			// A query with a placeholder vector is the only way to apply a filter
			final List<PineconeRecord> records = query( index, placeholderVector( index ), where, MAX_TOP_K, includeValues, includeMetadata );
			if ( records.size() >= MAX_TOP_K ) {
				throw new SQLException( "The filter matches at least " + MAX_TOP_K + " records of the index ["
						+ index.name() + "], but the Vectors API of Pinecone can't return more records for a filter" );
			}
			return ids == null ? records : retain( records, ids );
		}
		return fetch( index, ids != null ? ids : listIds( index ) );
	}

	private static List<PineconeRecord> retain(List<PineconeRecord> records, List<String> ids) {
		final Set<String> idSet = new HashSet<>( ids );
		final List<PineconeRecord> result = new ArrayList<>();
		for ( PineconeRecord record : records ) {
			if ( idSet.contains( record.id ) ) {
				result.add( record );
			}
		}
		return result;
	}

	private static JsonArray placeholderVector(IndexInfo index) {
		// Not the zero vector, for which the cosine similarity is undefined
		final JsonArray vector = new JsonArray( index.dimension() );
		for ( int i = 0; i < index.dimension(); i++ ) {
			vector.add( i == 0 ? 1 : 0 );
		}
		return vector;
	}

	private List<String> listIds(IndexInfo index) throws SQLException {
		final List<String> ids = new ArrayList<>();
		String paginationToken = null;
		do {
			final StringBuilder path = new StringBuilder( "/vectors/list?limit=" ).append( LIST_PAGE_SIZE )
					.append( "&namespace=" ).append( PineconeConnection.encode( connection.namespace ) );
			if ( paginationToken != null ) {
				path.append( "&paginationToken=" ).append( PineconeConnection.encode( paginationToken ) );
			}
			final JsonObject response = connection.dataRequest( index, "GET", path.toString(), null ).getAsJsonObject();
			if ( response.get( "vectors" ) instanceof JsonArray vectors ) {
				for ( JsonElement vector : vectors ) {
					ids.add( vector.getAsJsonObject().get( "id" ).getAsString() );
				}
			}
			paginationToken = response.get( "pagination" ) instanceof JsonObject pagination
					&& pagination.get( "next" ) instanceof JsonPrimitive next ? next.getAsString() : null;
		} while ( paginationToken != null && !paginationToken.isEmpty() );
		return ids;
	}

	private List<PineconeRecord> fetch(IndexInfo index, List<String> ids) throws SQLException {
		final List<PineconeRecord> records = new ArrayList<>( ids.size() );
		final String prefix = "/vectors/fetch?namespace=" + PineconeConnection.encode( connection.namespace );
		final List<String> batch = new ArrayList<>();
		StringBuilder path = new StringBuilder( prefix );
		// The ids are distinct, since a record is only returned once
		for ( String id : new java.util.LinkedHashSet<>( ids ) ) {
			final String parameter = "&ids=" + PineconeConnection.encode( id );
			if ( !batch.isEmpty() && path.length() + parameter.length() > FETCH_URL_LENGTH ) {
				fetch( index, path.toString(), batch, records );
				batch.clear();
				path = new StringBuilder( prefix );
			}
			batch.add( id );
			path.append( parameter );
		}
		if ( !batch.isEmpty() ) {
			fetch( index, path.toString(), batch, records );
		}
		return records;
	}

	private void fetch(IndexInfo index, String path, List<String> ids, List<PineconeRecord> records) throws SQLException {
		final JsonObject response = connection.dataRequest( index, "GET", path, null ).getAsJsonObject();
		if ( response.get( "vectors" ) instanceof JsonObject vectors ) {
			// Retain the order of the ids
			for ( String id : ids ) {
				if ( vectors.get( id ) instanceof JsonObject vector ) {
					records.add( toRecord( vector ) );
				}
			}
		}
	}

	private static PineconeRecord toRecord(JsonObject vector) {
		final PineconeRecord record = new PineconeRecord(
				vector.get( "id" ).getAsString(),
				vector.get( "values" ) instanceof JsonArray values ? values : null,
				vector.get( "metadata" ) instanceof JsonObject metadata ? metadata : null
		);
		if ( vector.get( "score" ) instanceof JsonPrimitive score ) {
			record.score = score.getAsDouble();
		}
		return record;
	}

	private List<PineconeRecord> query(
			IndexInfo index,
			JsonElement vector,
			JsonElement where,
			long topK,
			boolean includeValues,
			boolean includeMetadata) throws SQLException {
		final JsonObject body = namespaced();
		body.add( "vector", vector );
		body.addProperty( "topK", topK );
		if ( where != null ) {
			body.add( "filter", where );
		}
		body.addProperty( "includeValues", includeValues );
		body.addProperty( "includeMetadata", includeMetadata );
		final JsonObject response = connection.dataRequest( index, "POST", "/query", body ).getAsJsonObject();
		final List<PineconeRecord> records = new ArrayList<>();
		if ( response.get( "matches" ) instanceof JsonArray matches ) {
			for ( JsonElement match : matches ) {
				records.add( toRecord( match.getAsJsonObject() ) );
			}
		}
		return records;
	}

	@Override
	long count(IndexInfo index, List<String> ids, JsonElement where) throws SQLException {
		if ( ids != null || where != null ) {
			return find( index, ids, where, false, false ).size();
		}
		final JsonObject response = connection.dataRequest( index, "POST", "/describe_index_stats", new JsonObject() )
				.getAsJsonObject();
		if ( response.get( "namespaces" ) instanceof JsonObject namespaces
				&& namespaces.get( connection.namespace ) instanceof JsonObject namespace
				&& namespace.get( "vectorCount" ) instanceof JsonPrimitive vectorCount ) {
			return vectorCount.getAsLong();
		}
		return 0;
	}

	@Override
	List<PineconeRecord> search(
			IndexInfo index,
			JsonElement vector,
			List<String> ids,
			JsonElement where,
			Long limit,
			boolean includeValues,
			boolean includeMetadata) throws SQLException {
		if ( limit != null && limit > MAX_TOP_K ) {
			throw new SQLException( "Pinecone returns at most " + MAX_TOP_K
					+ " records for a vector search, but " + limit + " were requested" );
		}
		if ( !vector.isJsonArray() ) {
			throw sparseVectorsNotSupported();
		}
		// The Vectors API can't restrict a query to ids, so the ids are applied on all records that match
		final boolean all = limit == null || ids != null;
		final List<PineconeRecord> records = query( index, vector, where, all ? MAX_TOP_K : limit, includeValues, includeMetadata );
		if ( all && records.size() >= MAX_TOP_K ) {
			throw new SQLException( "The vector search matches at least " + MAX_TOP_K + " records of the index ["
					+ index.name() + "], but Pinecone can't return more records. Limit the number of results of the query" );
		}
		return ids == null ? records : retain( records, ids );
	}
}
