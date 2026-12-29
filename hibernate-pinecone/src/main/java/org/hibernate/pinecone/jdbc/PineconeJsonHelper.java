/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonArray;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Helper for serializing and parsing {@link PineconeStatementDefinition} objects,
 * which can be used to construct native queries.
 */
public final class PineconeJsonHelper {

	/**
	 * The name that refers to the id of a Pinecone record.
	 */
	public static final String ID_KEY = "#id";
	/**
	 * The name that refers to the embedding of a Pinecone record.
	 */
	public static final String EMBEDDING_KEY = "#embedding";
	/**
	 * The name that refers to the sparse vector of a Pinecone document, which only the Documents API supports.
	 */
	public static final String SPARSE_EMBEDDING_KEY = "#sparse_embedding";
	/**
	 * The prefix of a field that produces the distance of a nearest neighbor search.
	 * The prefix is followed by the name of the distance function e.g. <code>#distance:cosine_distance</code>.
	 */
	public static final String DISTANCE_FIELD_PREFIX = "#distance:";
	/**
	 * The key of the JSON object that represents a {@link PineconeParameterValue}.
	 */
	public static final String PARAMETER_KEY = "$p";
	/**
	 * The key of the JSON object that represents a {@link PineconeNullValue}.
	 */
	public static final String NULL_KEY = "$null";

	private static final Gson GSON = gsonBuilder().create();

	private static final Gson NULL_SERIALIZING_GSON = gsonBuilder().serializeNulls().create();

	private static GsonBuilder gsonBuilder() {
		return new GsonBuilder()
				.disableHtmlEscaping()
				.serializeSpecialFloatingPointValues()
				.registerTypeHierarchyAdapter( PineconeValue.class, new ValueAdapter() )
				.registerTypeAdapter( PineconeOperator.class, new OperatorAdapter() );
	}

	private PineconeJsonHelper() {
	}

	/**
	 * The name of the JSON object member that tells the type of a statement.
	 */
	public static final String TYPE_KEY = "type";

	private static final Map<String, Class<? extends PineconeStatementDefinition>> STATEMENT_TYPES;

	static {
		final Map<String, Class<? extends PineconeStatementDefinition>> statementTypes = new LinkedHashMap<>();
		statementTypes.put( "CREATE_INDEX", PineconeCreateIndex.class );
		statementTypes.put( "DROP_INDEX", PineconeDropIndex.class );
		statementTypes.put( "TRUNCATE_INDEX", PineconeTruncateIndex.class );
		statementTypes.put( "ADD", PineconeAdd.class );
		statementTypes.put( "UPSERT", PineconeUpsert.class );
		statementTypes.put( "UPDATE", PineconeUpdate.class );
		statementTypes.put( "DELETE", PineconeDelete.class );
		statementTypes.put( "GET", PineconeGet.class );
		statementTypes.put( "QUERY", PineconeQuery.class );
		STATEMENT_TYPES = statementTypes;
	}

	/**
	 * Serializes the statement to a JSON object, whose {@value #TYPE_KEY} member tells the type of the statement.
	 */
	public static String serializeDefinition(PineconeStatementDefinition definition) {
		final JsonObject json = new JsonObject();
		for ( Map.Entry<String, Class<? extends PineconeStatementDefinition>> entry : STATEMENT_TYPES.entrySet() ) {
			if ( entry.getValue() == definition.getClass() ) {
				json.addProperty( TYPE_KEY, entry.getKey() );
			}
		}
		for ( Map.Entry<String, JsonElement> entry : GSON.toJsonTree( definition ).getAsJsonObject().entrySet() ) {
			json.add( entry.getKey(), entry.getValue() );
		}
		return GSON.toJson( json );
	}

	public static PineconeStatementDefinition parseDefinition(String json) {
		final JsonElement element = JsonParser.parseString( json );
		if ( !( element instanceof JsonObject object )
				|| !( object.remove( TYPE_KEY ) instanceof JsonPrimitive type ) ) {
			throw new JsonParseException( "Pinecone statement requires a type" );
		}
		final Class<? extends PineconeStatementDefinition> statementType = STATEMENT_TYPES.get( type.getAsString() );
		if ( statementType == null ) {
			throw new JsonParseException( "Unknown Pinecone statement type [" + type.getAsString()
					+ "], expected one of: " + STATEMENT_TYPES.keySet() );
		}
		return GSON.fromJson( object, statementType );
	}

	public static JsonElement parse(String json) {
		return JsonParser.parseString( json );
	}

	/**
	 * Serializes the JSON element, retaining {@code null} object members,
	 * since a {@code null} metadata value instructs Pinecone to remove a metadata key.
	 */
	public static String toJson(JsonElement element) {
		return NULL_SERIALIZING_GSON.toJson( element );
	}

	/**
	 * Parses the JSON form of a value.
	 */
	public static PineconeValue parseValue(String json) {
		return toValue( JsonParser.parseString( json ) );
	}

	/**
	 * Serializes the value to its JSON form.
	 */
	public static String toJson(PineconeValue value) {
		return toJsonTree( value ).toString();
	}

	private static JsonElement toJsonTree(PineconeValue value) {
		if ( value instanceof PineconeStringValue string ) {
			return new JsonPrimitive( string.value() );
		}
		else if ( value instanceof PineconeNumberValue number ) {
			return new JsonPrimitive( number.value() );
		}
		else if ( value instanceof PineconeBooleanValue bool ) {
			return new JsonPrimitive( bool.value() );
		}
		else if ( value instanceof PineconeArrayValue array ) {
			final JsonArray elements = new JsonArray( array.elements().size() );
			for ( PineconeValue element : array.elements() ) {
				elements.add( toJsonTree( element ) );
			}
			return elements;
		}
		else if ( value instanceof PineconeParameterValue parameter ) {
			return object( PARAMETER_KEY, new JsonPrimitive( parameter.index() ) );
		}
		else {
			return object( NULL_KEY, new JsonPrimitive( true ) );
		}
	}

	private static PineconeValue toValue(JsonElement json) {
		if ( json == null || json.isJsonNull() ) {
			return new PineconeNullValue();
		}
		else if ( json instanceof JsonPrimitive primitive ) {
			if ( primitive.isString() ) {
				return new PineconeStringValue( primitive.getAsString() );
			}
			else if ( primitive.isBoolean() ) {
				return new PineconeBooleanValue( primitive.getAsBoolean() );
			}
			else {
				return new PineconeNumberValue( primitive.getAsNumber() );
			}
		}
		else if ( json instanceof JsonArray array ) {
			final List<PineconeValue> elements = new ArrayList<>( array.size() );
			for ( JsonElement element : array ) {
				elements.add( toValue( element ) );
			}
			return new PineconeArrayValue( elements );
		}
		final JsonObject object = json.getAsJsonObject();
		if ( object.size() == 1 ) {
			if ( object.get( PARAMETER_KEY ) instanceof JsonPrimitive index ) {
				return new PineconeParameterValue( index.getAsInt() );
			}
			else if ( object.has( NULL_KEY ) ) {
				return new PineconeNullValue();
			}
		}
		throw new JsonParseException( "Invalid Pinecone value: " + json );
	}

	private static JsonObject object(String key, JsonElement value) {
		final JsonObject object = new JsonObject();
		object.add( key, value );
		return object;
	}

	private static final class ValueAdapter implements JsonSerializer<PineconeValue>, JsonDeserializer<PineconeValue> {
		@Override
		public JsonElement serialize(PineconeValue value, Type type, JsonSerializationContext context) {
			return toJsonTree( value );
		}

		@Override
		public PineconeValue deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
			return toValue( json );
		}
	}

	/**
	 * Serializes a string that holds JSON as nested JSON instead of as string.
	 */
	static final class RawJsonAdapter implements JsonSerializer<String>, JsonDeserializer<String> {
		@Override
		public JsonElement serialize(String json, Type type, JsonSerializationContext context) {
			return JsonParser.parseString( json );
		}

		@Override
		public String deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
			return json instanceof JsonPrimitive primitive && primitive.isString() ? primitive.getAsString() : json.toString();
		}
	}

	private static final class OperatorAdapter implements JsonSerializer<PineconeOperator>, JsonDeserializer<PineconeOperator> {
		@Override
		public JsonElement serialize(PineconeOperator operator, Type type, JsonSerializationContext context) {
			return new JsonPrimitive( operator.symbol() );
		}

		@Override
		public PineconeOperator deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
			try {
				return PineconeOperator.fromSymbol( json.getAsString() );
			}
			catch (IllegalArgumentException e) {
				throw new JsonParseException( e.getMessage(), e );
			}
		}
	}
}
