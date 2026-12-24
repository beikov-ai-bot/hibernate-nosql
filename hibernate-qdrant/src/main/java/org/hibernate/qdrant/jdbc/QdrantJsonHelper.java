/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc;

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
 * Helper for serializing and parsing {@link QdrantStatementDefinition} objects,
 * which can be used to construct native queries.
 */
public final class QdrantJsonHelper {

	/**
	 * The name that refers to the id of a point.
	 */
	public static final String ID_KEY = "#id";
	/**
	 * The prefix of a field that produces the distance of a nearest neighbor search.
	 * The prefix is followed by the name of the distance function e.g. <code>#distance:cosine_distance</code>.
	 */
	public static final String DISTANCE_FIELD_PREFIX = "#distance:";
	/**
	 * The prefix of a field that refers to a named vector of a point instead of a payload entry.
	 * The prefix is followed by the name of the vector e.g. <code>#vector:embedding</code>.
	 */
	public static final String VECTOR_FIELD_PREFIX = "#vector:";
	/**
	 * The key of the JSON object that represents a {@link QdrantParameterValue}.
	 */
	public static final String PARAMETER_KEY = "$p";
	/**
	 * The key of the JSON object that represents a {@link QdrantNullValue}.
	 */
	public static final String NULL_KEY = "$null";
	/**
	 * The key of a filter condition that matches every point if its operand is null and no point otherwise.
	 */
	public static final String IS_NULL_KEY = "$is_null";
	/**
	 * The key of a filter condition that matches no point if its operand is null and every point otherwise.
	 */
	public static final String IS_NOT_NULL_KEY = "$is_not_null";

	private static final Gson GSON = gsonBuilder().create();

	private static final Gson NULL_SERIALIZING_GSON = gsonBuilder().serializeNulls().create();

	private static GsonBuilder gsonBuilder() {
		return new GsonBuilder()
				.disableHtmlEscaping()
				.serializeSpecialFloatingPointValues()
				.registerTypeHierarchyAdapter( QdrantValue.class, new ValueAdapter() )
				.registerTypeAdapter( QdrantOperator.class, new OperatorAdapter() );
	}

	private QdrantJsonHelper() {
	}

	/**
	 * The name of the JSON object member that tells the type of a statement.
	 */
	public static final String TYPE_KEY = "type";

	private static final Map<String, Class<? extends QdrantStatementDefinition>> STATEMENT_TYPES;

	static {
		final Map<String, Class<? extends QdrantStatementDefinition>> statementTypes = new LinkedHashMap<>();
		statementTypes.put( "CREATE_COLLECTION", QdrantCreateCollection.class );
		statementTypes.put( "DROP_COLLECTION", QdrantDropCollection.class );
		statementTypes.put( "TRUNCATE_COLLECTION", QdrantTruncateCollection.class );
		statementTypes.put( "ADD", QdrantAdd.class );
		statementTypes.put( "UPSERT", QdrantUpsert.class );
		statementTypes.put( "UPDATE", QdrantUpdate.class );
		statementTypes.put( "DELETE", QdrantDelete.class );
		statementTypes.put( "GET", QdrantGet.class );
		statementTypes.put( "QUERY", QdrantQuery.class );
		STATEMENT_TYPES = statementTypes;
	}

	/**
	 * Serializes the statement to a JSON object, whose {@value #TYPE_KEY} member tells the type of the statement.
	 */
	public static String serializeDefinition(QdrantStatementDefinition definition) {
		final JsonObject json = new JsonObject();
		for ( Map.Entry<String, Class<? extends QdrantStatementDefinition>> entry : STATEMENT_TYPES.entrySet() ) {
			if ( entry.getValue() == definition.getClass() ) {
				json.addProperty( TYPE_KEY, entry.getKey() );
			}
		}
		for ( Map.Entry<String, JsonElement> entry : GSON.toJsonTree( definition ).getAsJsonObject().entrySet() ) {
			json.add( entry.getKey(), entry.getValue() );
		}
		return GSON.toJson( json );
	}

	public static QdrantStatementDefinition parseDefinition(String json) {
		final JsonElement element = JsonParser.parseString( json );
		if ( !( element instanceof JsonObject object )
				|| !( object.remove( TYPE_KEY ) instanceof JsonPrimitive type ) ) {
			throw new JsonParseException( "Qdrant statement requires a type" );
		}
		final Class<? extends QdrantStatementDefinition> statementType = STATEMENT_TYPES.get( type.getAsString() );
		if ( statementType == null ) {
			throw new JsonParseException( "Unknown Qdrant statement type [" + type.getAsString()
					+ "], expected one of: " + STATEMENT_TYPES.keySet() );
		}
		return GSON.fromJson( object, statementType );
	}

	public static JsonElement parse(String json) {
		return JsonParser.parseString( json );
	}

	/**
	 * Serializes the JSON element, retaining {@code null} object members.
	 */
	public static String toJson(JsonElement element) {
		return NULL_SERIALIZING_GSON.toJson( element );
	}

	/**
	 * Parses the JSON form of a value.
	 */
	public static QdrantValue parseValue(String json) {
		return toValue( JsonParser.parseString( json ) );
	}

	/**
	 * Serializes the value to its JSON form.
	 */
	public static String toJson(QdrantValue value) {
		return toJsonTree( value ).toString();
	}

	private static JsonElement toJsonTree(QdrantValue value) {
		if ( value instanceof QdrantStringValue string ) {
			return new JsonPrimitive( string.value() );
		}
		else if ( value instanceof QdrantNumberValue number ) {
			return new JsonPrimitive( number.value() );
		}
		else if ( value instanceof QdrantBooleanValue bool ) {
			return new JsonPrimitive( bool.value() );
		}
		else if ( value instanceof QdrantArrayValue array ) {
			final JsonArray elements = new JsonArray( array.elements().size() );
			for ( QdrantValue element : array.elements() ) {
				elements.add( toJsonTree( element ) );
			}
			return elements;
		}
		else if ( value instanceof QdrantParameterValue parameter ) {
			return object( PARAMETER_KEY, new JsonPrimitive( parameter.index() ) );
		}
		else {
			return object( NULL_KEY, new JsonPrimitive( true ) );
		}
	}

	private static QdrantValue toValue(JsonElement json) {
		if ( json == null || json.isJsonNull() ) {
			return new QdrantNullValue();
		}
		else if ( json instanceof JsonPrimitive primitive ) {
			if ( primitive.isString() ) {
				return new QdrantStringValue( primitive.getAsString() );
			}
			else if ( primitive.isBoolean() ) {
				return new QdrantBooleanValue( primitive.getAsBoolean() );
			}
			else {
				return new QdrantNumberValue( primitive.getAsNumber() );
			}
		}
		else if ( json instanceof JsonArray array ) {
			final List<QdrantValue> elements = new ArrayList<>( array.size() );
			for ( JsonElement element : array ) {
				elements.add( toValue( element ) );
			}
			return new QdrantArrayValue( elements );
		}
		final JsonObject object = json.getAsJsonObject();
		if ( object.size() == 1 ) {
			if ( object.get( PARAMETER_KEY ) instanceof JsonPrimitive index ) {
				return new QdrantParameterValue( index.getAsInt() );
			}
			else if ( object.has( NULL_KEY ) ) {
				return new QdrantNullValue();
			}
		}
		throw new JsonParseException( "Invalid Qdrant value: " + json );
	}

	private static JsonObject object(String key, JsonElement value) {
		final JsonObject object = new JsonObject();
		object.add( key, value );
		return object;
	}

	private static final class ValueAdapter implements JsonSerializer<QdrantValue>, JsonDeserializer<QdrantValue> {
		@Override
		public JsonElement serialize(QdrantValue value, Type type, JsonSerializationContext context) {
			return toJsonTree( value );
		}

		@Override
		public QdrantValue deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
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

	private static final class OperatorAdapter implements JsonSerializer<QdrantOperator>, JsonDeserializer<QdrantOperator> {
		@Override
		public JsonElement serialize(QdrantOperator operator, Type type, JsonSerializationContext context) {
			return new JsonPrimitive( operator.symbol() );
		}

		@Override
		public QdrantOperator deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
			try {
				return QdrantOperator.fromSymbol( json.getAsString() );
			}
			catch (IllegalArgumentException e) {
				throw new JsonParseException( e.getMessage(), e );
			}
		}
	}
}
