/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.jdbc.internal;

import com.google.gson.JsonParser;
import io.qdrant.client.grpc.Common.Condition;
import io.qdrant.client.grpc.Common.FieldCondition;
import io.qdrant.client.grpc.Common.Filter;
import io.qdrant.client.grpc.Common.GeoPolygon;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the conversion of filters in the syntax of the Qdrant REST API to the filters of the gRPC API,
 * for the conditions that can't be tested through the mapping of an entity.
 */
public class QdrantFiltersTest {

	private static Filter filter(String json) throws SQLException {
		return QdrantFilters.toFilter( JsonParser.parseString( json ), null );
	}

	private static FieldCondition field(String json) throws SQLException {
		final Filter filter = filter( json );
		assertEquals( 1, filter.getMustCount() );
		final Condition condition = filter.getMust( 0 );
		assertTrue( condition.hasField(), condition.toString() );
		return condition.getField();
	}

	@Test
	public void testGeoRadius() throws SQLException {
		final FieldCondition field = field(
				"{\"key\":\"location\",\"geo_radius\":{\"center\":{\"lon\":13.4,\"lat\":52.5},\"radius\":1000}}" );
		assertEquals( "location", field.getKey() );
		assertEquals( 13.4, field.getGeoRadius().getCenter().getLon() );
		assertEquals( 52.5, field.getGeoRadius().getCenter().getLat() );
		assertEquals( 1000f, field.getGeoRadius().getRadius() );
	}

	@Test
	public void testGeoBoundingBox() throws SQLException {
		final FieldCondition field = field( "{\"must\":[{\"key\":\"location\",\"geo_bounding_box\":"
				+ "{\"top_left\":{\"lon\":0,\"lat\":50},\"bottom_right\":{\"lon\":5,\"lat\":45}}}]}" );
		assertEquals( 0, field.getGeoBoundingBox().getTopLeft().getLon() );
		assertEquals( 50, field.getGeoBoundingBox().getTopLeft().getLat() );
		assertEquals( 5, field.getGeoBoundingBox().getBottomRight().getLon() );
		assertEquals( 45, field.getGeoBoundingBox().getBottomRight().getLat() );
	}

	@Test
	public void testGeoPolygon() throws SQLException {
		final GeoPolygon polygon = field( "{\"key\":\"location\",\"geo_polygon\":{"
				+ "\"exterior\":{\"points\":[{\"lon\":0,\"lat\":0},{\"lon\":4,\"lat\":0},{\"lon\":4,\"lat\":4},{\"lon\":0,\"lat\":0}]},"
				+ "\"interiors\":[{\"points\":[{\"lon\":1,\"lat\":1},{\"lon\":2,\"lat\":1},{\"lon\":2,\"lat\":2},{\"lon\":1,\"lat\":1}]}]}}" )
				.getGeoPolygon();
		assertEquals( 4, polygon.getExterior().getPointsCount() );
		assertEquals( 4, polygon.getExterior().getPoints( 1 ).getLon() );
		assertEquals( 1, polygon.getInteriorsCount() );
		assertEquals( 2, polygon.getInteriors( 0 ).getPoints( 2 ).getLat() );
	}

	@Test
	public void testFieldFlags() throws SQLException {
		assertTrue( field( "{\"key\":\"tags\",\"is_empty\":true}" ).getIsEmpty() );
		final FieldCondition notEmpty = field( "{\"key\":\"tags\",\"is_empty\":false}" );
		assertTrue( notEmpty.hasIsEmpty() );
		assertFalse( notEmpty.getIsEmpty() );
		assertTrue( field( "{\"key\":\"tags\",\"is_null\":true}" ).getIsNull() );
		// The other form of these conditions
		assertEquals( "tags", filter( "{\"is_empty\":{\"key\":\"tags\"}}" ).getMust( 0 ).getIsEmpty().getKey() );
	}

	@Test
	public void testSlice() throws SQLException {
		final Condition condition = filter( "{\"slice\":{\"total\":4,\"index\":1}}" ).getMust( 0 );
		assertEquals( 4, condition.getSlice().getTotal() );
		assertEquals( 1, condition.getSlice().getIndex() );
	}

	@Test
	public void testMinShould() throws SQLException {
		final String conditions = "{\"key\":\"a\",\"match\":{\"value\":\"x\"}},{\"key\":\"b\",\"match\":{\"value\":\"y\"}}";
		final Filter filter = filter( "{\"min_should\":{\"conditions\":[" + conditions + "],\"min_count\":2}}" );
		assertEquals( 2, filter.getMinShould().getConditionsCount() );
		assertEquals( 2, filter.getMinShould().getMinCount() );
		// A condition with null as operand never matches, so it does not count
		final String nullCondition = "{\"key\":\"c\",\"match\":{\"value\":null}}";
		assertEquals( 2, filter( "{\"min_should\":{\"conditions\":[" + conditions + "," + nullCondition + "],\"min_count\":2}}" )
				.getMinShould().getConditionsCount() );
		// The filter can't match if there are less conditions left than required
		assertNull( filter( "{\"min_should\":{\"conditions\":[" + conditions + "," + nullCondition + "],\"min_count\":3}}" ) );
	}
}
