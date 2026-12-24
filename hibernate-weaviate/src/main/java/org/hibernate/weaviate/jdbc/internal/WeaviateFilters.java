/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.weaviate.client6.v1.api.collections.query.Filter;
import io.weaviate.client6.v1.api.collections.query.FilterOperand;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;

import java.math.BigInteger;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Converts a filter in the <code>where</code> filter syntax of the Weaviate REST and GraphQL API,
 * in which the parameter markers were already replaced with the bound values, to a {@link Filter} of the client.
 * <p>
 * A comparison with <code>null</code> is never true, and Weaviate has no filter that matches nothing,
 * so the result of the conversion is a {@link Condition}, which is either a filter or a constant.
 */
final class WeaviateFilters {

	/**
	 * The id of an object, as path of a condition.
	 */
	static final String ID_PATH = "id";
	/**
	 * The lowest id, which every id is greater than or equal to.
	 */
	static final String MIN_UUID = "00000000-0000-0000-0000-000000000000";

	private static final String LENGTH_PREFIX = "len(";
	// The integers that a 64-bit float can represent exactly, which is what Weaviate stores an integer as
	private static final long MAX_EXACT_INTEGER = 1L << 53;

	private WeaviateFilters() {
	}

	/**
	 * Either a filter, or a constant that matches every object or no object.
	 */
	static final class Condition {
		static final Condition ALWAYS = new Condition( null, false );
		static final Condition NEVER = new Condition( null, true );

		private final Filter filter;
		private final boolean never;

		private Condition(Filter filter, boolean never) {
			this.filter = filter;
			this.never = never;
		}

		static Condition of(Filter filter) {
			return new Condition( filter, false );
		}

		/**
		 * Whether no object can match.
		 */
		boolean isNever() {
			return never;
		}

		/**
		 * Whether every object matches.
		 */
		boolean isAlways() {
			return !never && filter == null;
		}

		/**
		 * The filter, or <code>null</code> if this is a constant.
		 */
		Filter filter() {
			return filter;
		}

		/**
		 * The filter that matches the same objects, which is a filter that matches every object for {@link #ALWAYS}.
		 */
		Filter requireFilter() {
			if ( never ) {
				throw new IllegalStateException( "No filter for a condition that matches nothing" );
			}
			return filter == null ? Filter.uuid().gte( MIN_UUID ) : filter;
		}
	}

	/**
	 * Converts the filter and the id restriction of a statement.
	 *
	 * @param where The filter, or <code>null</code> if there is none
	 * @param ids The ids to restrict to, or <code>null</code> if there is no such restriction
	 */
	static Condition toCondition(JsonElement where, List<String> ids) throws SQLException {
		final List<Condition> conditions = new ArrayList<>( 2 );
		if ( ids != null ) {
			conditions.add( idCondition( ids ) );
		}
		if ( !isAbsent( where ) ) {
			conditions.add( condition( where ) );
		}
		return allOf( conditions );
	}

	static Condition idCondition(List<String> ids) {
		if ( ids.isEmpty() ) {
			return Condition.NEVER;
		}
		return Condition.of(
				ids.size() == 1
						? Filter.uuid().eq( ids.get( 0 ) )
						: Filter.uuid().containsAny( ids.toArray( new String[0] ) )
		);
	}

	private static Condition condition(JsonElement json) throws SQLException {
		if ( !( json instanceof JsonObject object ) ) {
			throw new SQLException( "Expected a filter object, but got: " + json );
		}
		if ( object.size() == 1 && object.has( WeaviateJsonHelper.IS_NULL_KEY ) ) {
			return isAbsent( object.get( WeaviateJsonHelper.IS_NULL_KEY ) ) ? Condition.ALWAYS : Condition.NEVER;
		}
		else if ( object.size() == 1 && object.has( WeaviateJsonHelper.IS_NOT_NULL_KEY ) ) {
			return isAbsent( object.get( WeaviateJsonHelper.IS_NOT_NULL_KEY ) ) ? Condition.NEVER : Condition.ALWAYS;
		}
		else if ( object.size() == 1 && object.has( WeaviateJsonHelper.NO_NULL_KEY ) ) {
			final JsonElement operand = object.get( WeaviateJsonHelper.NO_NULL_KEY );
			if ( isAbsent( operand ) ) {
				return Condition.NEVER;
			}
			else if ( operand instanceof JsonArray array ) {
				for ( JsonElement element : flatten( array ) ) {
					if ( isAbsent( element ) ) {
						return Condition.NEVER;
					}
				}
			}
			return Condition.ALWAYS;
		}
		if ( !( object.get( "operator" ) instanceof JsonPrimitive operatorElement ) || !operatorElement.isString() ) {
			throw new SQLException( "A filter requires an operator, but got: " + object );
		}
		final String operator = operatorElement.getAsString();
		switch ( operator ) {
			case "And":
			case "Or":
			case "Not":
				if ( !( object.get( "operands" ) instanceof JsonArray operands ) || operands.isEmpty() ) {
					throw new SQLException( "The operator [" + operator + "] requires operands, but got: " + object );
				}
				final List<Condition> conditions = new ArrayList<>( operands.size() );
				for ( JsonElement operand : operands ) {
					conditions.add( condition( operand ) );
				}
				if ( operator.equals( "And" ) ) {
					return allOf( conditions );
				}
				else if ( operator.equals( "Or" ) ) {
					return anyOf( conditions );
				}
				else if ( conditions.size() != 1 ) {
					throw new SQLException( "The operator [Not] requires a single operand, but got: " + object );
				}
				return not( conditions.get( 0 ) );
			default:
				return pathCondition( object, operator );
		}
	}

	static Condition not(Condition condition) {
		if ( condition.isNever() ) {
			return Condition.ALWAYS;
		}
		else if ( condition.isAlways() ) {
			return Condition.NEVER;
		}
		return Condition.of( Filter.not( condition.filter() ) );
	}

	static Condition anyOf(List<Condition> conditions) {
		final List<FilterOperand> filters = new ArrayList<>( conditions.size() );
		for ( Condition condition : conditions ) {
			if ( condition.isAlways() ) {
				return Condition.ALWAYS;
			}
			else if ( !condition.isNever() ) {
				filters.add( condition.filter() );
			}
		}
		if ( filters.isEmpty() ) {
			return Condition.NEVER;
		}
		return Condition.of( filters.size() == 1 ? (Filter) filters.get( 0 ) : Filter.or( filters ) );
	}

	static Condition allOf(List<Condition> conditions) {
		final List<FilterOperand> filters = new ArrayList<>( conditions.size() );
		for ( Condition condition : conditions ) {
			if ( condition.isNever() ) {
				return Condition.NEVER;
			}
			else if ( !condition.isAlways() ) {
				filters.add( condition.filter() );
			}
		}
		if ( filters.isEmpty() ) {
			return Condition.ALWAYS;
		}
		return Condition.of( filters.size() == 1 ? (Filter) filters.get( 0 ) : Filter.and( filters ) );
	}

	/**
	 * The kinds of values of a condition, which correspond to the keys of the value of a condition.
	 */
	private enum ValueKind {
		TEXT( "valueText" ),
		// The deprecated name of a text value
		STRING( "valueString" ),
		INT( "valueInt" ),
		NUMBER( "valueNumber" ),
		BOOLEAN( "valueBoolean" ),
		DATE( "valueDate" );

		final String key;

		ValueKind(String key) {
			this.key = key;
		}
	}

	private static Condition pathCondition(JsonObject object, String operator) throws SQLException {
		if ( !( object.get( "path" ) instanceof JsonArray pathArray ) || pathArray.size() != 1
				|| !( pathArray.get( 0 ) instanceof JsonPrimitive pathElement ) || !pathElement.isString() ) {
			throw new SQLException( "The operator [" + operator
					+ "] requires a path with a single property name, but got: " + object );
		}
		final String path = pathElement.getAsString();
		if ( operator.equals( "WithinGeoRange" ) ) {
			return withinGeoRange( path, object );
		}
		ValueKind valueKind = null;
		for ( ValueKind kind : ValueKind.values() ) {
			if ( object.has( kind.key ) ) {
				if ( valueKind != null ) {
					throw new SQLException( "A condition requires a single value, but got: " + object );
				}
				valueKind = kind;
			}
		}
		if ( valueKind == null ) {
			throw new SQLException( "A condition requires one of valueText, valueInt, valueNumber, valueBoolean "
					+ "and valueDate, but got: " + object );
		}
		final JsonElement value = object.get( valueKind.key );
		final boolean id = path.equals( ID_PATH ) || path.equals( "_id" );
		switch ( operator ) {
			case "IsNull":
				if ( isAbsent( value ) ) {
					return Condition.NEVER;
				}
				else if ( !( value instanceof JsonPrimitive primitive ) || !primitive.isBoolean() ) {
					throw new SQLException( "The operator [IsNull] requires a valueBoolean, but got: " + object );
				}
				else if ( id ) {
					// Every object has an id
					return value.getAsBoolean() ? Condition.NEVER : Condition.ALWAYS;
				}
				return Condition.of( Filter.property( propertyName( path ) ).isNull( value.getAsBoolean() ) );
			case "Equal":
			case "NotEqual":
			case "GreaterThan":
			case "GreaterThanEqual":
			case "LessThan":
			case "LessThanEqual":
				if ( isAbsent( value ) ) {
					// A comparison with null is never true
					return Condition.NEVER;
				}
				return Condition.of(
						id
								? idComparison( operator, toUuid( value ) )
								: comparison( builder( path ), operator, toOperand( value, valueKind, object ) )
				);
			case "Like":
			case "SqlLike":
				final JsonElement escape = object.get( "escape" );
				if ( isAbsent( value ) || object.has( "escape" ) && isAbsent( escape ) ) {
					// A like predicate with a null pattern or a null escape character is never true
					return Condition.NEVER;
				}
				else if ( id ) {
					throw new SQLException( "The operator [" + operator + "] is not supported for the id: " + object );
				}
				final String pattern = toOperand( value, ValueKind.TEXT, object ).toString();
				if ( operator.equals( "Like" ) ) {
					return Condition.of( builder( path ).like( pattern ) );
				}
				final String escapeString = escape == null ? "" : escape.getAsString();
				return like( path, pattern, escapeString.isEmpty() ? null : escapeString.charAt( 0 ) );
			case "ContainsAny":
			case "ContainsAll":
			case "ContainsNone":
				if ( isAbsent( value ) ) {
					return Condition.NEVER;
				}
				return contains( path, id, operator, flatten( value ), valueKind, object );
			default:
				throw new SQLException( "Unsupported filter operator [" + operator + "] in: " + object );
		}
	}

	private static Filter.FilterBuilder builder(String path) {
		return path.startsWith( LENGTH_PREFIX ) && path.endsWith( ")" )
				? Filter.propertyLen( propertyName( path.substring( LENGTH_PREFIX.length(), path.length() - 1 ) ) )
				: Filter.property( propertyName( path ) );
	}

	private static Filter comparison(Filter.FilterBuilder builder, String operator, Object operand) {
		return switch ( operator ) {
			case "Equal" -> builder.eq( operand );
			case "NotEqual" -> builder.ne( operand );
			case "GreaterThan" -> builder.gt( operand );
			case "GreaterThanEqual" -> builder.gte( operand );
			case "LessThan" -> builder.lt( operand );
			default -> builder.lte( operand );
		};
	}

	private static Filter idComparison(String operator, String uuid) {
		return switch ( operator ) {
			case "Equal" -> Filter.uuid().eq( uuid );
			case "NotEqual" -> Filter.uuid().ne( uuid );
			case "GreaterThan" -> Filter.uuid().gt( uuid );
			case "GreaterThanEqual" -> Filter.uuid().gte( uuid );
			case "LessThan" -> Filter.uuid().lt( uuid );
			default -> Filter.uuid().lte( uuid );
		};
	}

	private static Condition contains(
			String path,
			boolean id,
			String operator,
			List<JsonElement> elements,
			ValueKind valueKind,
			JsonObject object) throws SQLException {
		final boolean any = operator.equals( "ContainsAny" );
		final List<JsonElement> values = new ArrayList<>( elements.size() );
		for ( JsonElement element : elements ) {
			if ( !isAbsent( element ) ) {
				values.add( element );
			}
			else if ( !any ) {
				// Whether a value is unlike null, or whether null is contained, is unknown
				return Condition.NEVER;
			}
		}
		if ( values.isEmpty() ) {
			// Nothing is contained in an empty list, whereas all elements of an empty list are contained
			return any ? Condition.NEVER : Condition.ALWAYS;
		}
		if ( id ) {
			final String[] uuids = new String[values.size()];
			for ( int i = 0; i < uuids.length; i++ ) {
				uuids[i] = toUuid( values.get( i ) );
			}
			return switch ( operator ) {
				case "ContainsAny" -> Condition.of( Filter.uuid().containsAny( uuids ) );
				case "ContainsNone" -> Condition.of( Filter.uuid().containsNone( uuids ) );
				default -> throw new SQLException( "The operator [ContainsAll] is not supported for the id: " + object );
			};
		}
		final Filter.FilterBuilder builder = builder( path );
		final Object[] operands = new Object[values.size()];
		boolean allLongs = true;
		for ( int i = 0; i < operands.length; i++ ) {
			operands[i] = toOperand( values.get( i ), valueKind, object );
			allLongs = allLongs && operands[i] instanceof Long;
		}
		final Filter filter;
		switch ( valueKind ) {
			case BOOLEAN:
				final Boolean[] booleans = new Boolean[operands.length];
				System.arraycopy( operands, 0, booleans, 0, operands.length );
				filter = switch ( operator ) {
					case "ContainsAny" -> builder.containsAny( booleans );
					case "ContainsAll" -> builder.containsAll( booleans );
					default -> builder.containsNone( booleans );
				};
				break;
			case DATE:
				final OffsetDateTime[] dates = new OffsetDateTime[operands.length];
				System.arraycopy( operands, 0, dates, 0, operands.length );
				filter = switch ( operator ) {
					case "ContainsAny" -> builder.containsAny( dates );
					case "ContainsAll" -> builder.containsAll( dates );
					default -> builder.containsNone( dates );
				};
				break;
			case INT:
			case NUMBER:
				if ( allLongs ) {
					final Long[] longs = new Long[operands.length];
					System.arraycopy( operands, 0, longs, 0, operands.length );
					filter = switch ( operator ) {
						case "ContainsAny" -> builder.containsAny( longs );
						case "ContainsAll" -> builder.containsAll( longs );
						default -> builder.containsNone( longs );
					};
				}
				else {
					final Double[] doubles = new Double[operands.length];
					for ( int i = 0; i < operands.length; i++ ) {
						doubles[i] = ( (Number) operands[i] ).doubleValue();
					}
					filter = switch ( operator ) {
						case "ContainsAny" -> builder.containsAny( doubles );
						case "ContainsAll" -> builder.containsAll( doubles );
						default -> builder.containsNone( doubles );
					};
				}
				break;
			default:
				final String[] strings = new String[operands.length];
				System.arraycopy( operands, 0, strings, 0, operands.length );
				filter = switch ( operator ) {
					case "ContainsAny" -> builder.containsAny( strings );
					case "ContainsAll" -> builder.containsAll( strings );
					default -> builder.containsNone( strings );
				};
				break;
		}
		return Condition.of( filter );
	}

	private static Condition withinGeoRange(String path, JsonObject object) throws SQLException {
		try {
			final JsonObject range = object.getAsJsonObject( "valueGeoRange" );
			final JsonObject coordinates = range.getAsJsonObject( "geoCoordinates" );
			return Condition.of( Filter.property( propertyName( path ) ).withinGeoRange(
					coordinates.get( "latitude" ).getAsFloat(),
					coordinates.get( "longitude" ).getAsFloat(),
					range.getAsJsonObject( "distance" ).get( "max" ).getAsFloat()
			) );
		}
		catch (RuntimeException e) {
			throw new SQLException( "The operator [WithinGeoRange] requires a valueGeoRange with geoCoordinates "
					+ "and a maximum distance, but got: " + object, e );
		}
	}

	/**
	 * Converts the value of a condition to what the client expects for the kind of value.
	 */
	private static Object toOperand(JsonElement value, ValueKind valueKind, JsonObject object) throws SQLException {
		if ( !( value instanceof JsonPrimitive primitive ) ) {
			throw new SQLException( "Expected a single value for " + valueKind.key + ", but got: " + object );
		}
		try {
			switch ( valueKind ) {
				case INT:
					if ( primitive.isNumber() && !isIntegral( primitive ) ) {
						return primitive.getAsDouble();
					}
					return primitive.getAsLong();
				case NUMBER:
					return primitive.getAsDouble();
				case BOOLEAN:
					if ( !primitive.isBoolean() ) {
						throw new SQLException( "Expected a boolean for valueBoolean, but got: " + object );
					}
					return primitive.getAsBoolean();
				case DATE:
					return toDate( primitive.getAsString() );
				default:
					return primitive.getAsString();
			}
		}
		catch (NumberFormatException e) {
			throw new SQLException( "Expected a number for " + valueKind.key + ", but got: " + object, e );
		}
	}

	static OffsetDateTime toDate(String value) throws SQLException {
		try {
			return OffsetDateTime.parse( value );
		}
		catch (DateTimeParseException e) {
			try {
				return Instant.parse( value ).atOffset( ZoneOffset.UTC );
			}
			catch (DateTimeParseException e2) {
				throw new SQLException( "Expected an RFC 3339 timestamp, but got: " + value, e );
			}
		}
	}

	/**
	 * Converts a SQL like pattern to a pattern of Weaviate, in which <code>*</code> matches any number of characters
	 * and <code>?</code> matches a single character. Weaviate has no means to match these two characters literally,
	 * and its wildcards do not match a line break.
	 */
	private static Condition like(String path, String pattern, Character escape) throws SQLException {
		final Filter.FilterBuilder builder = builder( path );
		final StringBuilder weaviatePattern = new StringBuilder( pattern.length() );
		boolean wildcard = false;
		// Whether the pattern matches every text
		boolean matchAll = !pattern.isEmpty();
		for ( int i = 0; i < pattern.length(); i++ ) {
			char c = pattern.charAt( i );
			final boolean escaped = escape != null && c == escape;
			if ( escaped ) {
				if ( ++i == pattern.length() ) {
					throw new SQLException( "The like pattern ends with the escape character: " + pattern );
				}
				c = pattern.charAt( i );
			}
			if ( c == '*' || c == '?' ) {
				throw new SQLException( "Weaviate can't match the characters '*' and '?' literally, which the like pattern requires: "
						+ pattern );
			}
			else if ( !escaped && c == '%' ) {
				weaviatePattern.append( '*' );
				wildcard = true;
			}
			else if ( !escaped && c == '_' ) {
				weaviatePattern.append( '?' );
				wildcard = true;
				matchAll = false;
			}
			else {
				weaviatePattern.append( c );
				matchAll = false;
			}
		}
		if ( matchAll ) {
			// The wildcards of Weaviate do not match a line break, so test for the presence of a text instead.
			// Weaviate considers an empty text to be null, which the pattern matches
			return Condition.of( Filter.or( builder.isNotNull(), builder.eq( "" ) ) );
		}
		return Condition.of(
				wildcard
						? builder.like( weaviatePattern.toString() )
						: builder.eq( weaviatePattern.toString() )
		);
	}

	// -------------- Names

	/**
	 * Weaviate capitalizes the first letter of the name of a collection.
	 */
	static String collectionName(String name) {
		return name == null || name.isEmpty() || Character.isUpperCase( name.charAt( 0 ) )
				? name
				: Character.toUpperCase( name.charAt( 0 ) ) + name.substring( 1 );
	}

	/**
	 * Weaviate lowercases the first letter of the name of a property.
	 */
	static String propertyName(String name) {
		return name == null || name.isEmpty() || !Character.isUpperCase( name.charAt( 0 ) )
				? name
				: Character.toLowerCase( name.charAt( 0 ) ) + name.substring( 1 );
	}

	// -------------- Values

	static boolean isAbsent(JsonElement value) {
		return value == null || value.isJsonNull();
	}

	static boolean isIntegral(JsonPrimitive primitive) {
		final Number number = primitive.getAsNumber();
		if ( number instanceof Long || number instanceof Integer || number instanceof Short || number instanceof Byte
				|| number instanceof BigInteger ) {
			return true;
		}
		else if ( number instanceof Double || number instanceof Float ) {
			return false;
		}
		// A number that was parsed from JSON, or a decimal
		final String string = primitive.getAsString();
		for ( int i = 0; i < string.length(); i++ ) {
			final char c = string.charAt( i );
			if ( c == '.' || c == 'e' || c == 'E' || c == 'N' || c == 'I' ) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether Weaviate can store the integer exactly, which stores an integer as 64-bit float.
	 */
	static boolean isExactInteger(long value) {
		return value >= -MAX_EXACT_INTEGER && value <= MAX_EXACT_INTEGER;
	}

	/**
	 * The id of an object is a UUID. An integer id is represented as the UUID whose upper 64 bits are zero and
	 * whose lower 64 bits are the integer with the sign bit flipped, which is reversible and can't collide
	 * with the UUID of another integer. Weaviate compares UUIDs as unsigned numbers, so flipping the sign bit
	 * makes the order of the UUIDs the order of the integers.
	 */
	static String toUuid(long id) {
		return new UUID( 0L, id ^ Long.MIN_VALUE ).toString();
	}

	/**
	 * Returns the integer that the UUID represents, or <code>null</code> if it does not represent an integer.
	 */
	static Long toInteger(String uuid) {
		if ( uuid.length() == 36 && uuid.startsWith( "00000000-0000-0000-" ) ) {
			try {
				return UUID.fromString( uuid ).getLeastSignificantBits() ^ Long.MIN_VALUE;
			}
			catch (IllegalArgumentException e) {
				return null;
			}
		}
		return null;
	}

	static String toUuid(JsonElement value) throws SQLException {
		if ( value instanceof JsonPrimitive primitive ) {
			if ( primitive.isNumber() && isIntegral( primitive ) ) {
				try {
					return toUuid( primitive.getAsBigInteger().longValueExact() );
				}
				catch (ArithmeticException | NumberFormatException e) {
					throw new SQLException( "Weaviate only supports 64-bit integers and UUIDs as id, but got: " + value, e );
				}
			}
			else if ( primitive.isString() ) {
				try {
					return UUID.fromString( primitive.getAsString() ).toString();
				}
				catch (IllegalArgumentException e) {
					throw new SQLException( "Weaviate only supports integers and UUIDs as id, but got: " + value, e );
				}
			}
		}
		throw new SQLException( "Weaviate only supports integers and UUIDs as id, but got: " + value );
	}

	/**
	 * Converts the ids, where an array contributes all its elements. A <code>null</code> can't match any object.
	 */
	static List<String> toUuids(JsonElement value) throws SQLException {
		final List<JsonElement> elements = flatten( value );
		final List<String> uuids = new ArrayList<>( elements.size() );
		for ( JsonElement element : elements ) {
			if ( !isAbsent( element ) ) {
				uuids.add( toUuid( element ) );
			}
		}
		return uuids;
	}

	static List<JsonElement> flatten(JsonElement element) {
		final List<JsonElement> result = new ArrayList<>();
		flatten( result, element );
		return result;
	}

	private static void flatten(List<JsonElement> result, JsonElement element) {
		if ( element instanceof JsonArray array ) {
			for ( JsonElement arrayElement : array ) {
				flatten( result, arrayElement );
			}
		}
		else {
			result.add( element );
		}
	}
}
