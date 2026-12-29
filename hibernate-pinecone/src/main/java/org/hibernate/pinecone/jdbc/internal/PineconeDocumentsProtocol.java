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
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Documents API of Pinecone, which was introduced with the API version 2026-07 and accesses the indexes
 * that have a schema. A document consists of an id and fields. The fields that the schema of the index declares,
 * like the dense vector and the text fields, are the data of a document, all other fields are metadata.
 * <p>
 * Unlike the Vectors API, it can update and delete the documents that match a filter, remove a field
 * and select documents by filter without a vector search.
 */
final class PineconeDocumentsProtocol extends PineconeProtocol {

	private static final String ID_FIELD = "_id";
	private static final String SCORE_FIELD = "_score";
	private static final String REMOVE_FIELDS = "_remove_fields";
	// The name that addresses the default namespace in a path
	private static final String DEFAULT_NAMESPACE = "__default__";
	// The maximum number of documents and ids per request
	private static final int BATCH_SIZE = 1000;
	// A request can have at most 2 MB
	private static final int MAX_REQUEST_LENGTH = 1_500_000;
	private static final int LIST_PAGE_SIZE = 100;
	private static final int FETCH_PAGE_SIZE = 1000;

	PineconeDocumentsProtocol(PineconeConnection connection) {
		super( connection );
	}

	@Override
	void createIndex(PineconeCreateIndex definition) throws SQLException {
		final JsonObject fields = new JsonObject();
		if ( definition.getDimension() != null ) {
			final JsonObject vector = new JsonObject();
			vector.addProperty( "type", "dense_vector" );
			vector.addProperty( "dimension", definition.getDimension() );
			vector.addProperty( "metric", definition.getMetric() == null ? "cosine" : definition.getMetric() );
			fields.add(
					definition.getVectorField() == null ? PineconeCreateIndex.DEFAULT_VECTOR_FIELD : definition.getVectorField(),
					vector
			);
		}
		if ( definition.getSparseField() != null ) {
			final JsonObject sparseVector = new JsonObject();
			sparseVector.addProperty( "type", "sparse_vector" );
			fields.add( definition.getSparseField(), sparseVector );
		}
		if ( definition.getTextFields() != null ) {
			for ( String textField : definition.getTextFields() ) {
				final JsonObject text = new JsonObject();
				text.addProperty( "type", "string" );
				// A string field has to declare how it is searched, so use the default full-text search configuration
				text.add( "full_text_search", new JsonObject() );
				fields.add( textField, text );
			}
		}
		if ( fields.isEmpty() ) {
			throw new SQLException( "The index [" + definition.getIndex()
					+ "] needs a vector field or a text field, since the schema of a Pinecone index can't be empty" );
		}
		connection.controlRequest( "POST", "/indexes", connection.schemaIndex( definition.getIndex(), fields ), connection.apiVersion );
	}

	private String path(String operation) {
		final String namespace = connection.namespace.isEmpty() ? DEFAULT_NAMESPACE : connection.namespace;
		return "/namespaces/" + PineconeConnection.encode( namespace ) + ( operation == null ? "" : "/documents/" + operation );
	}

	private JsonObject post(IndexInfo index, String operation, JsonObject body) throws SQLException {
		return connection.dataRequest( index, "POST", path( operation ), body ) instanceof JsonObject response
				? response
				: new JsonObject();
	}

	private static String vectorField(IndexInfo index) throws SQLException {
		if ( index.vectorField() == null ) {
			throw new SQLException( "The index [" + index.name() + "] has no dense vector field" );
		}
		return index.vectorField();
	}

	private static String sparseField(IndexInfo index) throws SQLException {
		if ( index.sparseField() == null ) {
			throw new SQLException( "The index [" + index.name() + "] has no sparse vector field" );
		}
		return index.sparseField();
	}

	/**
	 * Sends the documents in requests that respect the limits of Pinecone.
	 */
	private void sendDocuments(IndexInfo index, String operation, List<JsonObject> documents) throws SQLException {
		JsonArray batch = new JsonArray();
		int length = 0;
		for ( JsonObject document : documents ) {
			final int documentLength = document.toString().length();
			if ( !batch.isEmpty() && ( batch.size() == BATCH_SIZE || length + documentLength > MAX_REQUEST_LENGTH ) ) {
				sendDocuments( index, operation, batch );
				batch = new JsonArray();
				length = 0;
			}
			batch.add( document );
			length += documentLength;
		}
		if ( !batch.isEmpty() ) {
			sendDocuments( index, operation, batch );
		}
	}

	private void sendDocuments(IndexInfo index, String operation, JsonArray documents) throws SQLException {
		final JsonObject body = new JsonObject();
		body.add( "documents", documents );
		post( index, operation, body );
	}

	@Override
	void upsert(IndexInfo index, List<PineconeRecord> records) throws SQLException {
		final List<JsonObject> documents = new ArrayList<>( records.size() );
		for ( PineconeRecord record : records ) {
			final JsonObject document = new JsonObject();
			document.addProperty( ID_FIELD, record.id );
			// Only an index without a dense vector field was created by something other than schema generation,
			// in which case the vector that the dialect adds for a table without vector column is not needed
			if ( index.vectorField() != null ) {
				document.add( index.vectorField(), record.values );
			}
			if ( record.sparseValues != null && !record.sparseValues.isJsonNull() ) {
				document.add( sparseField( index ), record.sparseValues );
			}
			if ( record.metadata != null ) {
				for ( Map.Entry<String, JsonElement> entry : record.metadata.entrySet() ) {
					document.add( entry.getKey(), entry.getValue() );
				}
			}
			documents.add( document );
		}
		sendDocuments( index, "upsert", documents );
	}

	@Override
	int update(IndexInfo index, PineconeRecord changes, List<String> ids, JsonElement where) throws SQLException {
		final JsonObject setFields = new JsonObject();
		final JsonArray removeFields = new JsonArray();
		// Whether a field of the schema is changed, which an update by filter can't do
		boolean changesData = false;
		if ( changes.values != null ) {
			setFields.add( vectorField( index ), changes.values );
			changesData = true;
		}
		if ( changes.sparseValues != null ) {
			if ( changes.sparseValues.isJsonNull() ) {
				removeFields.add( sparseField( index ) );
			}
			else {
				setFields.add( sparseField( index ), changes.sparseValues );
			}
			changesData = true;
		}
		if ( changes.metadata != null ) {
			for ( Map.Entry<String, JsonElement> entry : changes.metadata.entrySet() ) {
				changesData |= index.dataFields().contains( entry.getKey() );
				if ( entry.getValue().isJsonNull() ) {
					removeFields.add( entry.getKey() );
				}
				else {
					setFields.add( entry.getKey(), entry.getValue() );
				}
			}
		}
		if ( setFields.isEmpty() && removeFields.isEmpty() ) {
			return (int) Math.min( count( index, ids, where ), Integer.MAX_VALUE );
		}
		// Pinecone rejects a text-match operator in the filter of an update or delete
		if ( ids == null && where != null && !changesData && !PineconeConnection.usesTextMatch( where ) ) {
			final JsonObject body = new JsonObject();
			body.add( "filter", where );
			if ( !setFields.isEmpty() ) {
				body.add( "set_fields", setFields );
			}
			if ( !removeFields.isEmpty() ) {
				body.add( "remove_fields", removeFields );
			}
			return matchedRecords( post( index, "update", body ) );
		}
		// An update by id does not report whether the document exists, so the documents to update are determined first
		final List<PineconeRecord> records = find( index, ids, where, false, false );
		final List<JsonObject> documents = new ArrayList<>( records.size() );
		for ( PineconeRecord record : records ) {
			final JsonObject document = new JsonObject();
			document.addProperty( ID_FIELD, record.id );
			for ( Map.Entry<String, JsonElement> entry : setFields.entrySet() ) {
				document.add( entry.getKey(), entry.getValue() );
			}
			if ( !removeFields.isEmpty() ) {
				document.add( REMOVE_FIELDS, removeFields );
			}
			documents.add( document );
		}
		sendDocuments( index, "update", documents );
		return records.size();
	}

	private static int matchedRecords(JsonObject response) {
		// Pinecone omits the number when it could not be determined in time
		return response.get( "matched_records" ) instanceof JsonPrimitive matchedRecords
				? matchedRecords.getAsInt()
				: Statement.SUCCESS_NO_INFO;
	}

	@Override
	int delete(IndexInfo index, List<String> ids, JsonElement where) throws SQLException {
		if ( ids == null && where == null ) {
			final long count = count( index, null, null );
			truncate( index );
			return (int) Math.min( count, Integer.MAX_VALUE );
		}
		if ( ids == null && connection.nativeDeleteByFilter && !PineconeConnection.usesTextMatch( where ) ) {
			final JsonObject body = new JsonObject();
			body.add( "filter", where );
			return matchedRecords( post( index, "delete", body ) );
		}
		// A delete by id does not report whether the document exists, so the documents to delete are determined first
		final List<PineconeRecord> records = find( index, ids, where, false, false );
		for ( int start = 0; start < records.size(); start += BATCH_SIZE ) {
			final JsonArray batch = new JsonArray();
			for ( PineconeRecord record : records.subList( start, Math.min( records.size(), start + BATCH_SIZE ) ) ) {
				batch.add( record.id );
			}
			final JsonObject body = new JsonObject();
			body.add( "ids", batch );
			post( index, "delete", body );
		}
		return records.size();
	}

	@Override
	void truncate(IndexInfo index) throws SQLException {
		final JsonObject body = new JsonObject();
		body.addProperty( "delete_all", true );
		try {
			post( index, "delete", body );
		}
		catch (PineconeConnection.PineconeHttpException e) {
			if ( e.statusCode != 404 ) {
				throw e;
			}
			// A namespace only exists once it contains a document
		}
	}

	@Override
	List<PineconeRecord> find(
			IndexInfo index,
			List<String> ids,
			JsonElement where,
			boolean includeValues,
			boolean includeMetadata) throws SQLException {
		final JsonArray includeFields = includeFields( index, includeValues, includeMetadata );
		final List<PineconeRecord> records = new ArrayList<>();
		if ( where != null ) {
			String paginationToken = null;
			do {
				final JsonObject body = new JsonObject();
				body.add( "filter", where );
				body.addProperty( "limit", FETCH_PAGE_SIZE );
				if ( paginationToken != null ) {
					body.addProperty( "pagination_token", paginationToken );
				}
				addIncludeFields( body, includeFields );
				final JsonObject response = post( index, "fetch", body );
				addDocuments( index, response, null, records );
				paginationToken = nextPage( response );
			} while ( paginationToken != null );
			return ids == null ? records : retain( records, ids );
		}
		// The ids are distinct, since a document is only returned once
		final List<String> distinctIds = new ArrayList<>( new LinkedHashSet<>( ids != null ? ids : listIds( index ) ) );
		for ( int start = 0; start < distinctIds.size(); start += BATCH_SIZE ) {
			final List<String> batch = distinctIds.subList( start, Math.min( distinctIds.size(), start + BATCH_SIZE ) );
			final JsonArray batchIds = new JsonArray( batch.size() );
			for ( String id : batch ) {
				batchIds.add( id );
			}
			final JsonObject body = new JsonObject();
			body.add( "ids", batchIds );
			addIncludeFields( body, includeFields );
			addDocuments( index, post( index, "fetch", body ), batch, records );
		}
		return records;
	}

	/**
	 * The fields to return, or {@code null} for all fields.
	 */
	private static JsonArray includeFields(IndexInfo index, boolean includeValues, boolean includeMetadata) {
		if ( includeMetadata ) {
			// The metadata fields are not known, so everything is returned
			return null;
		}
		final JsonArray fields = new JsonArray();
		if ( includeValues ) {
			addVectorFields( index, fields );
		}
		if ( fields.isEmpty() ) {
			// The id is always returned, and naming it is a way to return nothing else, since no fields means all fields
			fields.add( ID_FIELD );
		}
		return fields;
	}

	private static void addVectorFields(IndexInfo index, JsonArray fields) {
		if ( index.vectorField() != null ) {
			fields.add( index.vectorField() );
		}
		if ( index.sparseField() != null ) {
			fields.add( index.sparseField() );
		}
	}

	private static void addIncludeFields(JsonObject body, JsonArray includeFields) {
		if ( includeFields != null ) {
			body.add( "include_fields", includeFields );
		}
	}

	private static String nextPage(JsonObject response) {
		return response.get( "pagination" ) instanceof JsonObject pagination
				&& pagination.get( "next" ) instanceof JsonPrimitive next
				&& !next.getAsString().isEmpty() ? next.getAsString() : null;
	}

	private static void addDocuments(IndexInfo index, JsonObject response, List<String> ids, List<PineconeRecord> records) {
		if ( response.get( "documents" ) instanceof JsonObject documents ) {
			if ( ids == null ) {
				for ( Map.Entry<String, JsonElement> entry : documents.entrySet() ) {
					records.add( toRecord( index, entry.getKey(), entry.getValue().getAsJsonObject() ) );
				}
			}
			else {
				// Retain the order of the ids
				for ( String id : ids ) {
					if ( documents.get( id ) instanceof JsonObject document ) {
						records.add( toRecord( index, id, document ) );
					}
				}
			}
		}
	}

	private static PineconeRecord toRecord(IndexInfo index, String id, JsonObject document) {
		JsonElement values = null;
		JsonElement sparseValues = null;
		JsonObject metadata = null;
		Double score = null;
		for ( Map.Entry<String, JsonElement> entry : document.entrySet() ) {
			final String field = entry.getKey();
			if ( field.equals( index.vectorField() ) ) {
				values = entry.getValue() instanceof JsonArray ? entry.getValue() : null;
			}
			else if ( field.equals( index.sparseField() ) ) {
				sparseValues = entry.getValue() instanceof JsonObject ? entry.getValue() : null;
			}
			else if ( field.equals( SCORE_FIELD ) ) {
				score = entry.getValue() instanceof JsonPrimitive primitive ? primitive.getAsDouble() : null;
			}
			// The other names that start with an underscore are reserved by Pinecone
			else if ( !field.startsWith( "_" ) ) {
				if ( metadata == null ) {
					metadata = new JsonObject();
				}
				metadata.add( field, entry.getValue() );
			}
		}
		final PineconeRecord record = new PineconeRecord( id, values, metadata );
		record.sparseValues = sparseValues;
		record.score = score;
		return record;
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

	private List<String> listIds(IndexInfo index) throws SQLException {
		final List<String> ids = new ArrayList<>();
		String paginationToken = null;
		do {
			final JsonObject body = new JsonObject();
			body.addProperty( "limit", LIST_PAGE_SIZE );
			if ( paginationToken != null ) {
				body.addProperty( "pagination_token", paginationToken );
			}
			final JsonObject response;
			try {
				response = post( index, "list", body );
			}
			catch (PineconeConnection.PineconeHttpException e) {
				if ( e.statusCode != 404 ) {
					throw e;
				}
				// A namespace only exists once it contains a document
				return ids;
			}
			if ( response.get( "documents" ) instanceof JsonArray documents ) {
				for ( JsonElement document : documents ) {
					ids.add( document.getAsJsonObject().get( ID_FIELD ).getAsString() );
				}
			}
			paginationToken = nextPage( response );
		} while ( paginationToken != null );
		return ids;
	}

	@Override
	long count(IndexInfo index, List<String> ids, JsonElement where) throws SQLException {
		if ( ids != null || where != null ) {
			return find( index, ids, where, false, false ).size();
		}
		try {
			if ( connection.dataRequest( index, "GET", path( null ), null ) instanceof JsonObject namespace
					&& namespace.get( "record_count" ) instanceof JsonPrimitive recordCount ) {
				// A 64-bit integer, which is serialized as string
				return Long.parseLong( recordCount.getAsString() );
			}
		}
		catch (PineconeConnection.PineconeHttpException e) {
			if ( e.statusCode != 404 ) {
				throw e;
			}
			// A namespace only exists once it contains a document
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
		// A search can't be restricted to ids, so the ids are applied on all documents that match
		final boolean all = limit == null || ids != null;
		final JsonObject scoring = new JsonObject();
		if ( vector.isJsonArray() ) {
			scoring.addProperty( "type", "dense_vector" );
			scoring.addProperty( "field", vectorField( index ) );
			scoring.add( "values", vector );
		}
		else {
			scoring.addProperty( "type", "sparse_vector" );
			scoring.addProperty( "field", sparseField( index ) );
			scoring.add( "sparse_values", vector );
		}
		final JsonArray scoreBy = new JsonArray();
		scoreBy.add( scoring );
		final JsonObject body = new JsonObject();
		body.add( "score_by", scoreBy );
		body.addProperty( "top_k", all ? MAX_TOP_K : limit );
		if ( where != null ) {
			body.add( "filter", where );
		}
		// A search only returns the id and the score by default
		final JsonArray includeFields = new JsonArray();
		if ( includeMetadata ) {
			includeFields.add( "*" );
		}
		else if ( includeValues ) {
			addVectorFields( index, includeFields );
		}
		if ( !includeFields.isEmpty() ) {
			body.add( "include_fields", includeFields );
		}
		final List<PineconeRecord> records = new ArrayList<>();
		if ( post( index, "search", body ).get( "matches" ) instanceof JsonArray matches ) {
			for ( JsonElement match : matches ) {
				final JsonObject document = match.getAsJsonObject();
				records.add( toRecord( index, document.get( ID_FIELD ).getAsString(), document ) );
			}
		}
		if ( all && records.size() >= MAX_TOP_K ) {
			throw new SQLException( "The vector search matches at least " + MAX_TOP_K + " records of the index ["
					+ index.name() + "], but Pinecone can't return more records. Limit the number of results of the query" );
		}
		return ids == null ? records : retain( records, ids );
	}
}
