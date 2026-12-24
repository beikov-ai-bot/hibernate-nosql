/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.protobuf.Timestamp;
import io.qdrant.client.ConditionFactory;
import io.qdrant.client.PointIdFactory;
import io.qdrant.client.grpc.Common.Condition;
import io.qdrant.client.grpc.Common.DatetimeRange;
import io.qdrant.client.grpc.Common.FieldCondition;
import io.qdrant.client.grpc.Common.Filter;
import io.qdrant.client.grpc.Common.GeoBoundingBox;
import io.qdrant.client.grpc.Common.GeoLineString;
import io.qdrant.client.grpc.Common.GeoPoint;
import io.qdrant.client.grpc.Common.GeoPolygon;
import io.qdrant.client.grpc.Common.GeoRadius;
import io.qdrant.client.grpc.Common.MinShould;
import io.qdrant.client.grpc.Common.PointId;
import io.qdrant.client.grpc.Common.Range;
import io.qdrant.client.grpc.Common.ValuesCount;

import java.math.BigInteger;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Converts a filter in the JSON syntax of the Qdrant REST API, in which the parameter markers were already replaced
 * by the bound values, to the filter of the Qdrant gRPC API. See
 * {@link org.hibernate.qdrant.jdbc.AbstractQdrantFilterableStatement#getWhere()} for the rules that are applied.
 */
final class QdrantFilters {

	// The largest integer magnitude up to which every integer can be represented as double
	private static final long MAX_SAFE_INTEGER = 1L << 53;

	// A condition that matches no point. Only the identity matters, since it is never sent
	private static final Condition NEVER = ConditionFactory.hasId( List.of() );
	// A condition that matches every point. Only the identity matters, since it is never sent
	private static final Condition ALWAYS = ConditionFactory.filter( Filter.getDefaultInstance() );

	private QdrantFilters() {
	}

	/**
	 * Converts the filter and restricts it to the given ids.
	 *
	 * @param where The filter, or {@code null} if there is none
	 * @param ids The ids to restrict the filter to, or {@code null} if there is no such restriction
	 * @return The filter, which is empty if it matches every point, or {@code null} if it matches no point
	 */
	static Filter toFilter(JsonElement where, List<PointId> ids) throws SQLException {
		if ( ids != null && ids.isEmpty() ) {
			return null;
		}
		final Filter filter = where == null || where.isJsonNull() ? Filter.getDefaultInstance() : toFilter( where );
		if ( filter == null || ids == null ) {
			return filter;
		}
		return filter.toBuilder().addMust( ConditionFactory.hasId( ids ) ).build();
	}

	private static Filter toFilter(JsonElement json) throws SQLException {
		if ( !( json instanceof JsonObject object ) ) {
			throw new SQLException( "Invalid filter: " + json );
		}
		if ( isFilter( object ) ) {
			return filter( object );
		}
		final Condition condition = condition( object );
		if ( condition == NEVER ) {
			return null;
		}
		else if ( condition == ALWAYS ) {
			return Filter.getDefaultInstance();
		}
		return Filter.newBuilder().addMust( condition ).build();
	}

	private static boolean isFilter(JsonObject object) {
		return object.has( "must" ) || object.has( "should" ) || object.has( "must_not" ) || object.has( "min_should" );
	}

	private static Filter filter(JsonObject object) throws SQLException {
		final Filter.Builder builder = Filter.newBuilder();
		for ( String clause : object.keySet() ) {
			if ( clause.equals( "min_should" ) ) {
				if ( !( object.get( clause ) instanceof JsonObject minShould )
						|| !( minShould.get( "min_count" ) instanceof JsonPrimitive minCountValue ) ) {
					throw new SQLException( "Invalid min_should clause in filter: " + object );
				}
				long minCount = minCountValue.getAsLong();
				final List<Condition> conditions = new ArrayList<>();
				for ( JsonElement element : elements( minShould.get( "conditions" ) ) ) {
					final Condition condition = condition( element );
					if ( condition == ALWAYS ) {
						minCount--;
					}
					else if ( condition != NEVER ) {
						conditions.add( condition );
					}
				}
				if ( minCount > conditions.size() ) {
					return null;
				}
				else if ( minCount > 0 ) {
					builder.setMinShould( MinShould.newBuilder().addAllConditions( conditions ).setMinCount( minCount ) );
				}
				continue;
			}
			final List<JsonElement> elements = elements( object.get( clause ) );
			switch ( clause ) {
				case "must":
					for ( JsonElement element : elements ) {
						final Condition condition = condition( element );
						if ( condition == NEVER ) {
							return null;
						}
						else if ( condition != ALWAYS ) {
							builder.addMust( condition );
						}
					}
					break;
				case "should":
					final List<Condition> should = new ArrayList<>( elements.size() );
					boolean satisfied = false;
					for ( JsonElement element : elements ) {
						final Condition condition = condition( element );
						if ( condition == ALWAYS ) {
							satisfied = true;
						}
						else if ( condition != NEVER ) {
							should.add( condition );
						}
					}
					if ( !satisfied && !elements.isEmpty() ) {
						if ( should.isEmpty() ) {
							return null;
						}
						builder.addAllShould( should );
					}
					break;
				case "must_not":
					for ( JsonElement element : elements ) {
						final Condition condition = condition( element );
						if ( condition == ALWAYS ) {
							return null;
						}
						else if ( condition != NEVER ) {
							builder.addMustNot( condition );
						}
					}
					break;
				default:
					throw new SQLException( "Unsupported filter clause [" + clause + "] in filter: " + object );
			}
		}
		return builder.build();
	}

	private static List<JsonElement> elements(JsonElement element) {
		if ( element == null || element.isJsonNull() ) {
			return List.of();
		}
		else if ( element instanceof JsonArray array ) {
			return array.asList();
		}
		return List.of( element );
	}

	private static Condition condition(JsonElement json) throws SQLException {
		if ( !( json instanceof JsonObject object ) ) {
			throw new SQLException( "Invalid filter condition: " + json );
		}
		if ( isFilter( object ) ) {
			return filterCondition( filter( object ) );
		}
		else if ( object.has( "has_id" ) ) {
			final List<PointId> ids = toPointIds( object.get( "has_id" ) );
			return ids.isEmpty() ? NEVER : ConditionFactory.hasId( ids );
		}
		else if ( object.has( QdrantJsonHelper.IS_NULL_KEY ) ) {
			return isAbsent( object.get( QdrantJsonHelper.IS_NULL_KEY ) ) ? ALWAYS : NEVER;
		}
		else if ( object.has( QdrantJsonHelper.IS_NOT_NULL_KEY ) ) {
			return isAbsent( object.get( QdrantJsonHelper.IS_NOT_NULL_KEY ) ) ? NEVER : ALWAYS;
		}
		else if ( object.get( "is_null" ) instanceof JsonObject isNull ) {
			return ConditionFactory.isNull( key( isNull, object ) );
		}
		else if ( object.get( "is_empty" ) instanceof JsonObject isEmpty ) {
			return ConditionFactory.isEmpty( key( isEmpty, object ) );
		}
		else if ( object.get( "slice" ) instanceof JsonObject slice ) {
			return ConditionFactory.slice( slice.get( "total" ).getAsInt(), slice.get( "index" ).getAsInt() );
		}
		else if ( object.has( "has_vector" ) ) {
			return ConditionFactory.hasVector( object.get( "has_vector" ).getAsString() );
		}
		else if ( object.has( "nested" ) && object.get( "nested" ) instanceof JsonObject nested ) {
			final Filter filter = toFilter( nested.get( "filter" ) );
			return filter == null ? NEVER : ConditionFactory.nested( key( nested, object ), filter );
		}
		else if ( object.get( "key" ) instanceof JsonPrimitive keyPrimitive ) {
			final String key = keyPrimitive.getAsString();
			if ( object.get( "match" ) instanceof JsonObject match ) {
				return match( key, match );
			}
			else if ( object.get( "range" ) instanceof JsonObject range ) {
				return range( key, range );
			}
			else if ( object.get( "values_count" ) instanceof JsonObject valuesCount ) {
				final ValuesCount.Builder builder = ValuesCount.newBuilder();
				for ( String bound : valuesCount.keySet() ) {
					final long value = valuesCount.get( bound ).getAsLong();
					switch ( bound ) {
						case "lt" -> builder.setLt( value );
						case "lte" -> builder.setLte( value );
						case "gt" -> builder.setGt( value );
						case "gte" -> builder.setGte( value );
						default -> throw new SQLException( "Unsupported values count bound: " + bound );
					}
				}
				return ConditionFactory.valuesCount( key, builder.build() );
			}
			else if ( object.get( "geo_radius" ) instanceof JsonObject geoRadius ) {
				return fieldCondition( key ).setGeoRadius(
						GeoRadius.newBuilder()
								.setCenter( geoPoint( geoRadius.get( "center" ), object ) )
								.setRadius( geoRadius.get( "radius" ).getAsFloat() )
				).build();
			}
			else if ( object.get( "geo_bounding_box" ) instanceof JsonObject geoBoundingBox ) {
				return fieldCondition( key ).setGeoBoundingBox(
						GeoBoundingBox.newBuilder()
								.setTopLeft( geoPoint( geoBoundingBox.get( "top_left" ), object ) )
								.setBottomRight( geoPoint( geoBoundingBox.get( "bottom_right" ), object ) )
				).build();
			}
			else if ( object.get( "geo_polygon" ) instanceof JsonObject geoPolygon ) {
				final GeoPolygon.Builder builder = GeoPolygon.newBuilder()
						.setExterior( geoLineString( geoPolygon.get( "exterior" ), object ) );
				for ( JsonElement interior : elements( geoPolygon.get( "interiors" ) ) ) {
					builder.addInteriors( geoLineString( interior, object ) );
				}
				return fieldCondition( key ).setGeoPolygon( builder ).build();
			}
			else if ( object.get( "is_empty" ) instanceof JsonPrimitive isEmpty && isEmpty.isBoolean() ) {
				// Whether the payload entry is absent, null or an empty array, or not
				return fieldCondition( key ).setIsEmpty( isEmpty.getAsBoolean() ).build();
			}
			else if ( object.get( "is_null" ) instanceof JsonPrimitive isNull && isNull.isBoolean() ) {
				// Whether the payload entry is null, or not
				return fieldCondition( key ).setIsNull( isNull.getAsBoolean() ).build();
			}
		}
		throw new SQLException( "Unsupported filter condition: " + json );
	}

	/**
	 * A condition on the payload entry with the given key, which the caller completes.
	 */
	private static FieldConditionBuilder fieldCondition(String key) {
		return new FieldConditionBuilder( FieldCondition.newBuilder().setKey( key ) );
	}

	private record FieldConditionBuilder(FieldCondition.Builder field) {
		FieldConditionBuilder setGeoRadius(GeoRadius.Builder geoRadius) {
			field.setGeoRadius( geoRadius );
			return this;
		}

		FieldConditionBuilder setGeoBoundingBox(GeoBoundingBox.Builder geoBoundingBox) {
			field.setGeoBoundingBox( geoBoundingBox );
			return this;
		}

		FieldConditionBuilder setGeoPolygon(GeoPolygon.Builder geoPolygon) {
			field.setGeoPolygon( geoPolygon );
			return this;
		}

		FieldConditionBuilder setIsEmpty(boolean isEmpty) {
			field.setIsEmpty( isEmpty );
			return this;
		}

		FieldConditionBuilder setIsNull(boolean isNull) {
			field.setIsNull( isNull );
			return this;
		}

		Condition build() {
			return Condition.newBuilder().setField( field ).build();
		}
	}

	private static GeoPoint geoPoint(JsonElement element, JsonObject condition) throws SQLException {
		if ( element instanceof JsonObject point && point.get( "lon" ) instanceof JsonPrimitive lon
				&& point.get( "lat" ) instanceof JsonPrimitive lat ) {
			return GeoPoint.newBuilder().setLon( lon.getAsDouble() ).setLat( lat.getAsDouble() ).build();
		}
		throw new SQLException( "Filter condition requires a geo point with lon and lat: " + condition );
	}

	private static GeoLineString geoLineString(JsonElement element, JsonObject condition) throws SQLException {
		if ( !( element instanceof JsonObject line ) ) {
			throw new SQLException( "Filter condition requires a line with points: " + condition );
		}
		final GeoLineString.Builder builder = GeoLineString.newBuilder();
		for ( JsonElement point : elements( line.get( "points" ) ) ) {
			builder.addPoints( geoPoint( point, condition ) );
		}
		return builder.build();
	}

	private static String key(JsonElement element, JsonObject condition) throws SQLException {
		if ( element instanceof JsonObject object && object.get( "key" ) instanceof JsonPrimitive key ) {
			return key.getAsString();
		}
		throw new SQLException( "Filter condition requires a key: " + condition );
	}

	private static Condition filterCondition(Filter filter) {
		if ( filter == null ) {
			return NEVER;
		}
		else if ( filter.equals( Filter.getDefaultInstance() ) ) {
			return ALWAYS;
		}
		else if ( filter.getMustCount() == 1 && filter.getShouldCount() == 0 && filter.getMustNotCount() == 0
				&& !filter.hasMinShould() ) {
			return filter.getMust( 0 );
		}
		return ConditionFactory.filter( filter );
	}

	private static Condition not(Condition condition) {
		if ( condition == NEVER ) {
			return ALWAYS;
		}
		else if ( condition == ALWAYS ) {
			return NEVER;
		}
		return ConditionFactory.filter( Filter.newBuilder().addMustNot( condition ).build() );
	}

	private static Condition anyOf(List<Condition> conditions) {
		if ( conditions.isEmpty() ) {
			return NEVER;
		}
		else if ( conditions.size() == 1 ) {
			return conditions.get( 0 );
		}
		return ConditionFactory.filter( Filter.newBuilder().addAllShould( conditions ).build() );
	}

	private static Condition allOf(List<Condition> conditions) {
		if ( conditions.isEmpty() ) {
			return ALWAYS;
		}
		else if ( conditions.size() == 1 ) {
			return conditions.get( 0 );
		}
		return ConditionFactory.filter( Filter.newBuilder().addAllMust( conditions ).build() );
	}

	private static Condition match(String key, JsonObject match) throws SQLException {
		if ( match.has( "like" ) || match.has( "not_like" ) ) {
			final boolean negated = match.has( "not_like" );
			final JsonElement pattern = match.get( negated ? "not_like" : "like" );
			final JsonElement escape = match.get( "escape" );
			if ( isAbsent( pattern ) || match.has( "escape" ) && isAbsent( escape ) ) {
				// A like predicate with a null pattern or a null escape character is never true
				return NEVER;
			}
			final String escapeString = escape == null ? "" : escape.getAsString();
			final Condition condition = like( key, pattern.getAsString(), escapeString.isEmpty() ? null : escapeString.charAt( 0 ) );
			return negated ? not( condition ) : condition;
		}
		if ( match.size() != 1 ) {
			throw new SQLException( "Invalid match condition: " + match );
		}
		final String operator = match.keySet().iterator().next();
		final JsonElement operand = match.get( operator );
		switch ( operator ) {
			case "value":
				return isAbsent( operand ) ? NEVER : valueCondition( key, operand, false );
			case "any": {
				// A null element can't match, so only the other elements matter
				return anyCondition( key, flatten( operand ), false );
			}
			case "except": {
				// The comparison with null is unknown, so a null element lets the condition match no point
				return containsNull( operand ) ? NEVER : exceptCondition( key, flatten( operand ) );
			}
			case "not_any": {
				// The negation of any, which as opposed to except also matches points that have no value for the key
				return containsNull( operand ) ? NEVER : not( anyCondition( key, flatten( operand ), true ) );
			}
			case "all": {
				if ( containsNull( operand ) ) {
					return NEVER;
				}
				final List<JsonElement> elements = flatten( operand );
				final List<Condition> conditions = new ArrayList<>( elements.size() );
				for ( JsonElement element : elements ) {
					conditions.add( valueCondition( key, element, true ) );
				}
				return allOf( conditions );
			}
			case "not_all": {
				if ( containsNull( operand ) ) {
					return NEVER;
				}
				final List<JsonElement> elements = flatten( operand );
				final List<Condition> conditions = new ArrayList<>( elements.size() );
				for ( JsonElement element : elements ) {
					conditions.add( not( valueCondition( key, element, true ) ) );
				}
				return anyOf( conditions );
			}
			case "text":
				return isAbsent( operand ) ? NEVER : ConditionFactory.matchText( key, operand.getAsString() );
			case "phrase":
				return isAbsent( operand ) ? NEVER : ConditionFactory.matchPhrase( key, operand.getAsString() );
			case "text_any":
				return isAbsent( operand ) ? NEVER : ConditionFactory.matchTextAny( key, operand.getAsString() );
			case "prefix":
				return isAbsent( operand ) ? NEVER : ConditionFactory.matchPrefix( key, operand.getAsString() );
			case "substring":
				return isAbsent( operand ) ? NEVER : ConditionFactory.matchSubstring( key, operand.getAsString() );
			default:
				throw new SQLException( "Unsupported match operator: " + operator );
		}
	}

	private static boolean allStrings(List<JsonElement> elements) {
		for ( JsonElement element : elements ) {
			if ( !( element instanceof JsonPrimitive primitive ) || !primitive.isString() ) {
				return false;
			}
		}
		return !elements.isEmpty();
	}

	private static boolean allIntegers(List<JsonElement> elements) {
		for ( JsonElement element : elements ) {
			if ( !( element instanceof JsonPrimitive primitive ) || !primitive.isNumber() || !isIntegral( primitive ) ) {
				return false;
			}
		}
		return !elements.isEmpty();
	}

	private static List<String> strings(List<JsonElement> elements) {
		final List<String> strings = new ArrayList<>( elements.size() );
		for ( JsonElement element : elements ) {
			strings.add( element.getAsString() );
		}
		return strings;
	}

	private static List<Long> integers(List<JsonElement> elements) {
		final List<Long> integers = new ArrayList<>( elements.size() );
		for ( JsonElement element : elements ) {
			integers.add( element.getAsLong() );
		}
		return integers;
	}

	/**
	 * @param anyNumber Whether an integer shall match floating point values as well, see
	 * {@link #valueCondition(String, JsonElement, boolean)}
	 */
	private static Condition anyCondition(String key, List<JsonElement> elements, boolean anyNumber) throws SQLException {
		if ( elements.size() > 1 && allStrings( elements ) ) {
			return ConditionFactory.matchKeywords( key, strings( elements ) );
		}
		else if ( !anyNumber && elements.size() > 1 && allIntegers( elements ) ) {
			return ConditionFactory.matchValues( key, integers( elements ) );
		}
		final List<Condition> conditions = new ArrayList<>( elements.size() );
		for ( JsonElement element : elements ) {
			conditions.add( valueCondition( key, element, anyNumber ) );
		}
		return anyOf( conditions );
	}

	/**
	 * The except condition of Qdrant, which matches the points that have a value other than the given ones.
	 */
	private static Condition exceptCondition(String key, List<JsonElement> elements) throws SQLException {
		if ( allStrings( elements ) ) {
			return ConditionFactory.matchExceptKeywords( key, strings( elements ) );
		}
		else if ( allIntegers( elements ) ) {
			return ConditionFactory.matchExceptValues( key, integers( elements ) );
		}
		throw new SQLException( "Qdrant only supports strings or integers for the except condition on [" + key
				+ "], but got: " + elements );
	}

	/**
	 * @param anyNumber Whether an integer shall match floating point values as well, which is the case
	 * for the conditions that Qdrant does not have. A match of Qdrant only matches integer payload values
	 */
	private static Condition valueCondition(String key, JsonElement value, boolean anyNumber) throws SQLException {
		if ( !( value instanceof JsonPrimitive primitive ) ) {
			throw new SQLException( "Unsupported value for a match condition on [" + key + "]: " + value );
		}
		if ( primitive.isString() ) {
			return ConditionFactory.matchKeyword( key, primitive.getAsString() );
		}
		else if ( primitive.isBoolean() ) {
			return ConditionFactory.match( key, primitive.getAsBoolean() );
		}
		if ( isIntegral( primitive ) ) {
			final long integer = primitive.getAsLong();
			if ( !anyNumber || Math.abs( integer ) > MAX_SAFE_INTEGER || integer == Long.MIN_VALUE ) {
				// A range can't tell a large integer from its neighbors
				return ConditionFactory.match( key, integer );
			}
		}
		// Qdrant can't match a number that is not an integer, but a range does, which also matches integers
		final double number = primitive.getAsDouble();
		return ConditionFactory.range( key, Range.newBuilder().setGte( number ).setLte( number ).build() );
	}

	private static Condition range(String key, JsonObject range) throws SQLException {
		boolean temporal = false;
		for ( String bound : range.keySet() ) {
			final JsonElement value = range.get( bound );
			if ( isAbsent( value ) ) {
				// A comparison with null is never true
				return NEVER;
			}
			if ( !( value instanceof JsonPrimitive primitive ) || primitive.isBoolean() ) {
				throw new SQLException( "Qdrant only supports range comparisons for numbers and date-times, but got: " + value );
			}
			temporal = temporal || primitive.isString();
		}
		if ( temporal ) {
			final DatetimeRange.Builder builder = DatetimeRange.newBuilder();
			for ( String bound : range.keySet() ) {
				final Timestamp value = toTimestamp( range.get( bound ).getAsString() );
				switch ( bound ) {
					case "lt" -> builder.setLt( value );
					case "lte" -> builder.setLte( value );
					case "gt" -> builder.setGt( value );
					case "gte" -> builder.setGte( value );
					default -> throw new SQLException( "Unsupported range bound: " + bound );
				}
			}
			return ConditionFactory.datetimeRange( key, builder.build() );
		}
		final Range.Builder builder = Range.newBuilder();
		for ( String bound : range.keySet() ) {
			final double value = range.get( bound ).getAsDouble();
			switch ( bound ) {
				case "lt" -> builder.setLt( value );
				case "lte" -> builder.setLte( value );
				case "gt" -> builder.setGt( value );
				case "gte" -> builder.setGte( value );
				default -> throw new SQLException( "Unsupported range bound: " + bound );
			}
		}
		return ConditionFactory.range( key, builder.build() );
	}

	private static Timestamp toTimestamp(String value) throws SQLException {
		Instant instant;
		try {
			instant = OffsetDateTime.parse( value ).toInstant();
		}
		catch (DateTimeParseException e1) {
			try {
				instant = LocalDateTime.parse( value ).toInstant( ZoneOffset.UTC );
			}
			catch (DateTimeParseException e2) {
				try {
					instant = LocalDate.parse( value ).atStartOfDay().toInstant( ZoneOffset.UTC );
				}
				catch (DateTimeParseException e3) {
					throw new SQLException(
							"Qdrant only supports range comparisons for numbers and date-times, but got: " + value );
				}
			}
		}
		return Timestamp.newBuilder().setSeconds( instant.getEpochSecond() ).setNanos( instant.getNano() ).build();
	}

	/**
	 * Converts a SQL like pattern to a condition. Qdrant can match a whole keyword, a prefix or a substring,
	 * so only patterns of the form <code>text</code>, <code>text%</code> and <code>%text%</code> are supported.
	 */
	private static Condition like(String key, String pattern, Character escape) throws SQLException {
		final StringBuilder text = new StringBuilder( pattern.length() );
		boolean leadingWildcard = false;
		boolean trailingWildcard = false;
		for ( int i = 0; i < pattern.length(); i++ ) {
			char c = pattern.charAt( i );
			final boolean escaped = escape != null && c == escape;
			if ( escaped ) {
				if ( ++i >= pattern.length() ) {
					throw new SQLException( "The like pattern ends with the escape character: " + pattern );
				}
				c = pattern.charAt( i );
			}
			if ( !escaped && c == '%' ) {
				if ( text.isEmpty() ) {
					leadingWildcard = true;
				}
				else {
					trailingWildcard = true;
				}
			}
			else if ( !escaped && c == '_' || trailingWildcard ) {
				throw unsupportedLikePattern( pattern );
			}
			else {
				text.append( c );
			}
		}
		if ( text.isEmpty() ) {
			// A pattern that only consists of wildcards matches every value, and the empty pattern the empty string
			return leadingWildcard
					? not( ConditionFactory.isEmpty( key ) )
					: ConditionFactory.matchKeyword( key, "" );
		}
		else if ( leadingWildcard && trailingWildcard ) {
			return ConditionFactory.matchSubstring( key, text.toString() );
		}
		else if ( leadingWildcard ) {
			throw unsupportedLikePattern( pattern );
		}
		else if ( trailingWildcard ) {
			return ConditionFactory.matchPrefix( key, text.toString() );
		}
		return ConditionFactory.matchKeyword( key, text.toString() );
	}

	private static SQLException unsupportedLikePattern(String pattern) {
		return new SQLException( "Qdrant only supports like patterns of the form 'text', 'text%' and '%text%', but got: "
				+ pattern );
	}

	// -------------- Values

	static boolean isAbsent(JsonElement value) {
		return value == null || value.isJsonNull();
	}

	/**
	 * Whether the number is an integer, as opposed to a floating point number.
	 */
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

	static PointId toPointId(JsonElement value) throws SQLException {
		if ( value instanceof JsonPrimitive primitive ) {
			if ( primitive.isNumber() && isIntegral( primitive ) ) {
				final long id = primitive.getAsLong();
				if ( id < 0 ) {
					throw new SQLException( "Qdrant only supports non-negative integers and UUIDs as id, but got: " + id );
				}
				return PointIdFactory.id( id );
			}
			else if ( primitive.isString() ) {
				try {
					return PointIdFactory.id( UUID.fromString( primitive.getAsString() ) );
				}
				catch (IllegalArgumentException e) {
					throw new SQLException(
							"Qdrant only supports non-negative integers and UUIDs as id, but got: " + value, e );
				}
			}
		}
		throw new SQLException( "Qdrant only supports non-negative integers and UUIDs as id, but got: " + value );
	}

	/**
	 * Converts the ids, flattening nested arrays. A null id can't match anything, so it is skipped.
	 */
	static List<PointId> toPointIds(JsonElement value) throws SQLException {
		final List<JsonElement> elements = flatten( value );
		final List<PointId> ids = new ArrayList<>( elements.size() );
		for ( JsonElement element : elements ) {
			ids.add( toPointId( element ) );
		}
		return ids;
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

	private static List<JsonElement> flatten(JsonElement element) {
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
		else if ( !isAbsent( element ) ) {
			result.add( element );
		}
	}
}
