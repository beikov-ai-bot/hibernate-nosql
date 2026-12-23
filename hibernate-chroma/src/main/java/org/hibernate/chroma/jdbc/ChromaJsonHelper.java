/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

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
 * Helper for serializing and parsing {@link ChromaStatementDefinition} objects,
 * which can be used to construct native queries.
 */
public final class ChromaJsonHelper {

	/**
	 * The name that refers to the id of a Chroma record.
	 */
	public static final String ID_KEY = "#id";
	/**
	 * The name that refers to the embedding of a Chroma record.
	 */
	public static final String EMBEDDING_KEY = "#embedding";
	/**
	 * The name that refers to the document of a Chroma record, also in a <code>where</code> filter.
	 */
	public static final String DOCUMENT_KEY = "#document";
	/**
	 * The prefix of a field that produces the distance of a nearest neighbor search.
	 * The prefix is followed by the name of the distance function e.g. <code>#distance:cosine_distance</code>.
	 */
	public static final String DISTANCE_FIELD_PREFIX = "#distance:";
	/**
	 * The key of the JSON object that represents a {@link ChromaParameterValue}.
	 */
	public static final String PARAMETER_KEY = "$p";
	/**
	 * The key of the JSON object that represents a {@link ChromaNullValue}.
	 */
	public static final String NULL_KEY = "$null";

	/**
	 * A regular expression that matches every document but the empty document. The driver stores a <code>null</code>
	 * document as empty document, so this tells whether a record has a document.
	 */
	public static final String NON_EMPTY_DOCUMENT_REGEX = "[\\s\\S]";
	/**
	 * A regular expression that matches no document.
	 */
	public static final String NO_DOCUMENT_REGEX = "a^";
	/**
	 * A metadata key that no record has, since Chroma rejects an empty metadata key, but accepts it in a filter.
	 * Chroma only reports the number of records that were actually deleted when a delete request has a filter,
	 * and a not equal comparison also matches records that lack the key, so a not equal comparison on this key
	 * is a filter that matches every record.
	 */
	public static final String ABSENT_METADATA_KEY = "";

	private static final Gson GSON = gsonBuilder().create();

	private static final Gson NULL_SERIALIZING_GSON = gsonBuilder().serializeNulls().create();

	private static GsonBuilder gsonBuilder() {
		return new GsonBuilder()
				.disableHtmlEscaping()
				.serializeSpecialFloatingPointValues()
				.registerTypeHierarchyAdapter( ChromaValue.class, new ValueAdapter() )
				.registerTypeAdapter( ChromaOperator.class, new OperatorAdapter() );
	}

	private ChromaJsonHelper() {
	}

	/**
	 * The name of the JSON object member that tells the type of a statement.
	 */
	public static final String TYPE_KEY = "type";

	private static final Map<String, Class<? extends ChromaStatementDefinition>> STATEMENT_TYPES;

	static {
		final Map<String, Class<? extends ChromaStatementDefinition>> statementTypes = new LinkedHashMap<>();
		statementTypes.put( "CREATE_COLLECTION", ChromaCreateCollection.class );
		statementTypes.put( "DROP_COLLECTION", ChromaDropCollection.class );
		statementTypes.put( "TRUNCATE_COLLECTION", ChromaTruncateCollection.class );
		statementTypes.put( "ADD", ChromaAdd.class );
		statementTypes.put( "UPSERT", ChromaUpsert.class );
		statementTypes.put( "UPDATE", ChromaUpdate.class );
		statementTypes.put( "DELETE", ChromaDelete.class );
		statementTypes.put( "GET", ChromaGet.class );
		statementTypes.put( "QUERY", ChromaQuery.class );
		STATEMENT_TYPES = statementTypes;
	}

	/**
	 * Serializes the statement to a JSON object, whose {@value #TYPE_KEY} member tells the type of the statement.
	 */
	public static String serializeDefinition(ChromaStatementDefinition definition) {
		final JsonObject json = new JsonObject();
		for ( Map.Entry<String, Class<? extends ChromaStatementDefinition>> entry : STATEMENT_TYPES.entrySet() ) {
			if ( entry.getValue() == definition.getClass() ) {
				json.addProperty( TYPE_KEY, entry.getKey() );
			}
		}
		for ( Map.Entry<String, JsonElement> entry : GSON.toJsonTree( definition ).getAsJsonObject().entrySet() ) {
			json.add( entry.getKey(), entry.getValue() );
		}
		return GSON.toJson( json );
	}

	public static ChromaStatementDefinition parseDefinition(String json) {
		final JsonElement element = JsonParser.parseString( json );
		if ( !( element instanceof JsonObject object )
				|| !( object.remove( TYPE_KEY ) instanceof JsonPrimitive type ) ) {
			throw new JsonParseException( "Chroma statement requires a type" );
		}
		final Class<? extends ChromaStatementDefinition> statementType = STATEMENT_TYPES.get( type.getAsString() );
		if ( statementType == null ) {
			throw new JsonParseException( "Unknown Chroma statement type [" + type.getAsString()
					+ "], expected one of: " + STATEMENT_TYPES.keySet() );
		}
		return GSON.fromJson( object, statementType );
	}

	public static JsonElement parse(String json) {
		return JsonParser.parseString( json );
	}

	/**
	 * Serializes the JSON element, retaining {@code null} object members,
	 * since a {@code null} metadata value instructs Chroma to remove a metadata key.
	 */
	public static String toJson(JsonElement element) {
		return NULL_SERIALIZING_GSON.toJson( element );
	}

	/**
	 * Parses the JSON form of a value.
	 */
	public static ChromaValue parseValue(String json) {
		return toValue( JsonParser.parseString( json ) );
	}

	/**
	 * Serializes the value to its JSON form.
	 */
	public static String toJson(ChromaValue value) {
		return toJsonTree( value ).toString();
	}

	private static JsonElement toJsonTree(ChromaValue value) {
		if ( value instanceof ChromaStringValue string ) {
			return new JsonPrimitive( string.value() );
		}
		else if ( value instanceof ChromaNumberValue number ) {
			return new JsonPrimitive( number.value() );
		}
		else if ( value instanceof ChromaBooleanValue bool ) {
			return new JsonPrimitive( bool.value() );
		}
		else if ( value instanceof ChromaArrayValue array ) {
			final JsonArray elements = new JsonArray( array.elements().size() );
			for ( ChromaValue element : array.elements() ) {
				elements.add( toJsonTree( element ) );
			}
			return elements;
		}
		else if ( value instanceof ChromaParameterValue parameter ) {
			return object( PARAMETER_KEY, new JsonPrimitive( parameter.index() ) );
		}
		else {
			return object( NULL_KEY, new JsonPrimitive( true ) );
		}
	}

	private static ChromaValue toValue(JsonElement json) {
		if ( json == null || json.isJsonNull() ) {
			return new ChromaNullValue();
		}
		else if ( json instanceof JsonPrimitive primitive ) {
			if ( primitive.isString() ) {
				return new ChromaStringValue( primitive.getAsString() );
			}
			else if ( primitive.isBoolean() ) {
				return new ChromaBooleanValue( primitive.getAsBoolean() );
			}
			else {
				return new ChromaNumberValue( primitive.getAsNumber() );
			}
		}
		else if ( json instanceof JsonArray array ) {
			final List<ChromaValue> elements = new ArrayList<>( array.size() );
			for ( JsonElement element : array ) {
				elements.add( toValue( element ) );
			}
			return new ChromaArrayValue( elements );
		}
		final JsonObject object = json.getAsJsonObject();
		if ( object.size() == 1 ) {
			if ( object.get( PARAMETER_KEY ) instanceof JsonPrimitive index ) {
				return new ChromaParameterValue( index.getAsInt() );
			}
			else if ( object.has( NULL_KEY ) ) {
				return new ChromaNullValue();
			}
		}
		throw new JsonParseException( "Invalid Chroma value: " + json );
	}

	private static JsonObject object(String key, JsonElement value) {
		final JsonObject object = new JsonObject();
		object.add( key, value );
		return object;
	}

	private static final class ValueAdapter implements JsonSerializer<ChromaValue>, JsonDeserializer<ChromaValue> {
		@Override
		public JsonElement serialize(ChromaValue value, Type type, JsonSerializationContext context) {
			return toJsonTree( value );
		}

		@Override
		public ChromaValue deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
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

	private static final class OperatorAdapter implements JsonSerializer<ChromaOperator>, JsonDeserializer<ChromaOperator> {
		@Override
		public JsonElement serialize(ChromaOperator operator, Type type, JsonSerializationContext context) {
			return new JsonPrimitive( operator.symbol() );
		}

		@Override
		public ChromaOperator deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
			try {
				return ChromaOperator.fromSymbol( json.getAsString() );
			}
			catch (IllegalArgumentException e) {
				throw new JsonParseException( e.getMessage(), e );
			}
		}
	}

	/**
	 * Converts a SQL like pattern of the form <code>%text%</code> to the text that a document must contain.
	 *
	 * @return The text, or {@code null} if the pattern has a different form
	 * @throws IllegalArgumentException If the pattern ends with the escape character
	 */
	public static String likePatternToContains(String pattern, Character escape) {
		final StringBuilder text = new StringBuilder( pattern.length() );
		// 0 = leading wildcards, 1 = text, 2 = trailing wildcards
		int state = 0;
		for ( int i = 0; i < pattern.length(); i++ ) {
			char c = pattern.charAt( i );
			final boolean escaped = escape != null && c == escape;
			if ( escaped ) {
				c = escapedCharacter( pattern, ++i );
			}
			if ( !escaped && c == '%' ) {
				if ( state == 1 ) {
					state = 2;
				}
			}
			else if ( !escaped && c == '_' || state == 2 || state == 0 && i == 0 ) {
				// A single character wildcard, text after the trailing wildcard or no leading wildcard
				return null;
			}
			else {
				state = 1;
				text.append( c );
			}
		}
		return state == 2 ? text.toString() : null;
	}

	/**
	 * Converts a SQL like pattern to a regular expression that finds a match in the documents that match the pattern.
	 * The regular expression is only anchored at the ends at which the pattern has no <code>%</code> wildcard,
	 * since Chroma evaluates an anchored expression that starts or ends with <code>.*</code> slower.
	 * Note that the regular expression for a pattern that only consists of <code>%</code> wildcards
	 * matches every document, including the empty document.
	 *
	 * @throws IllegalArgumentException If the pattern ends with the escape character
	 */
	public static String likePatternToRegex(String pattern, Character escape, boolean caseInsensitive) {
		final StringBuilder regex = new StringBuilder( pattern.length() + 16 );
		// Let the dot match line breaks as well, since a like wildcard matches any character
		regex.append( caseInsensitive ? "(?is)" : "(?s)" );
		final int prefixLength = regex.length();
		// The length of the regular expression without trailing wildcards
		int contentLength = prefixLength;
		boolean leadingWildcard = false;
		for ( int i = 0; i < pattern.length(); i++ ) {
			char c = pattern.charAt( i );
			final boolean escaped = escape != null && c == escape;
			if ( escaped ) {
				c = escapedCharacter( pattern, ++i );
			}
			if ( !escaped && c == '%' ) {
				if ( regex.length() == prefixLength ) {
					leadingWildcard = true;
				}
				else if ( regex.length() == contentLength ) {
					// Subsequent wildcards are redundant
					regex.append( ".*" );
				}
			}
			else {
				if ( !leadingWildcard && regex.length() == prefixLength ) {
					regex.append( '^' );
				}
				if ( !escaped && c == '_' ) {
					regex.append( '.' );
				}
				else {
					if ( REGEX_META_CHARACTERS.indexOf( c ) != -1 ) {
						regex.append( '\\' );
					}
					regex.append( c );
				}
				contentLength = regex.length();
			}
		}
		if ( regex.length() != contentLength ) {
			// A trailing wildcard, so there is no need for an anchor
			regex.setLength( contentLength );
		}
		else if ( contentLength != prefixLength ) {
			regex.append( '$' );
		}
		else if ( !leadingWildcard ) {
			// The empty pattern only matches the empty document
			regex.append( "^$" );
		}
		return regex.toString();
	}

	private static final String REGEX_META_CHARACTERS = "\\.+*?()|[]{}^$#&-~";

	private static char escapedCharacter(String pattern, int index) {
		if ( index >= pattern.length() ) {
			throw new IllegalArgumentException( "The like pattern ends with the escape character: " + pattern );
		}
		return pattern.charAt( index );
	}
}
