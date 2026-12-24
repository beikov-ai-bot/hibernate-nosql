/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc.internal;

import com.google.gson.JsonParser;
import org.hibernate.weaviate.jdbc.internal.WeaviateFilters.Condition;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the conversion of a where filter to a filter of the client, for what does not need a Weaviate instance.
 */
public class WeaviateFiltersTest {

	private static final String NAME_IS_X = "{\"path\":[\"name\"],\"operator\":\"Equal\",\"valueText\":\"x\"}";
	private static final String NAME_IS_NULL_VALUE = "{\"path\":[\"name\"],\"operator\":\"Equal\",\"valueText\":null}";

	private static Condition condition(String json) throws SQLException {
		return WeaviateFilters.toCondition( JsonParser.parseString( json ), null );
	}

	@Test
	public void testNoFilter() throws SQLException {
		assertTrue( WeaviateFilters.toCondition( null, null ).isAlways() );
		assertTrue( WeaviateFilters.toCondition( null, List.of() ).isNever() );
		final Condition ids = WeaviateFilters.toCondition( null, List.of( WeaviateFilters.toUuid( 1L ) ) );
		assertFalse( ids.isAlways() );
		assertFalse( ids.isNever() );
		assertNotNull( ids.filter() );
	}

	@Test
	public void testNullOperand() throws SQLException {
		// A comparison with null is never true
		assertTrue( condition( NAME_IS_NULL_VALUE ).isNever() );
		assertTrue( condition( "{\"operator\":\"And\",\"operands\":[" + NAME_IS_X + "," + NAME_IS_NULL_VALUE + "]}" ).isNever() );
		final Condition disjunction = condition( "{\"operator\":\"Or\",\"operands\":[" + NAME_IS_X + "," + NAME_IS_NULL_VALUE + "]}" );
		assertFalse( disjunction.isNever() );
		assertNotNull( disjunction.filter() );
	}

	@Test
	public void testConstantConditions() throws SQLException {
		assertTrue( condition( "{\"$is_null\":null}" ).isAlways() );
		assertTrue( condition( "{\"$is_null\":1}" ).isNever() );
		assertTrue( condition( "{\"$is_not_null\":1}" ).isAlways() );
		assertTrue( condition( "{\"$is_not_null\":null}" ).isNever() );
		assertTrue( condition( "{\"$no_null\":[1,2]}" ).isAlways() );
		assertTrue( condition( "{\"$no_null\":[1,null]}" ).isNever() );
		// A condition that always holds does not restrict a conjunction
		assertNull( condition( "{\"operator\":\"And\",\"operands\":[{\"$is_not_null\":1}]}" ).filter() );
		assertTrue( condition( "{\"operator\":\"Or\",\"operands\":[" + NAME_IS_X + ",{\"$is_not_null\":1}]}" ).isAlways() );
	}

	@Test
	public void testId() throws SQLException {
		// Every object has an id
		assertTrue( condition( "{\"path\":[\"id\"],\"operator\":\"IsNull\",\"valueBoolean\":true}" ).isNever() );
		assertTrue( condition( "{\"path\":[\"id\"],\"operator\":\"IsNull\",\"valueBoolean\":false}" ).isAlways() );
		assertThrows( SQLException.class, () -> condition( "{\"path\":[\"id\"],\"operator\":\"Equal\",\"valueText\":\"abc\"}" ) );
	}

	@Test
	public void testIntegerId() {
		// The sign bit is flipped, so that the order of the UUIDs is the order of the integers
		assertEquals( "00000000-0000-0000-8000-000000000001", WeaviateFilters.toUuid( 1L ) );
		assertEquals( "00000000-0000-0000-7fff-ffffffffffff", WeaviateFilters.toUuid( -1L ) );
		assertEquals( "00000000-0000-0000-0000-000000000000", WeaviateFilters.toUuid( Long.MIN_VALUE ) );
		assertEquals( "00000000-0000-0000-ffff-ffffffffffff", WeaviateFilters.toUuid( Long.MAX_VALUE ) );
		assertEquals( 1L, WeaviateFilters.toInteger( "00000000-0000-0000-8000-000000000001" ) );
		assertEquals( -1L, WeaviateFilters.toInteger( "00000000-0000-0000-7fff-ffffffffffff" ) );
		assertTrue( WeaviateFilters.toUuid( -1L ).compareTo( WeaviateFilters.toUuid( 0L ) ) < 0 );
		assertTrue( WeaviateFilters.toUuid( Long.MIN_VALUE ).compareTo( WeaviateFilters.toUuid( -1L ) ) < 0 );
		assertEquals( Long.MIN_VALUE, WeaviateFilters.toInteger( WeaviateFilters.toUuid( Long.MIN_VALUE ) ) );
		// Not an integer id
		assertNull( WeaviateFilters.toInteger( "123e4567-e89b-42d3-a456-426614174000" ) );
		assertNull( WeaviateFilters.toInteger( "42" ) );
	}

	@Test
	public void testLike() throws SQLException {
		assertNotNull( condition( "{\"path\":[\"name\"],\"operator\":\"SqlLike\",\"valueText\":\"a%b_c\"}" ).filter() );
		assertTrue( condition( "{\"path\":[\"name\"],\"operator\":\"SqlLike\",\"valueText\":null}" ).isNever() );
		// Weaviate can't match its wildcard characters literally
		assertThrows( SQLException.class,
				() -> condition( "{\"path\":[\"name\"],\"operator\":\"SqlLike\",\"valueText\":\"a*\"}" ) );
		assertThrows( SQLException.class,
				() -> condition( "{\"path\":[\"name\"],\"operator\":\"SqlLike\",\"valueText\":\"a?\"}" ) );
		assertThrows( SQLException.class,
				() -> condition( "{\"path\":[\"name\"],\"operator\":\"SqlLike\",\"valueText\":\"a!\",\"escape\":\"!\"}" ) );
	}

	@Test
	public void testInvalidFilter() {
		assertThrows( SQLException.class, () -> condition( "{\"path\":[\"name\"],\"valueText\":\"x\"}" ) );
		assertThrows( SQLException.class, () -> condition( "{\"path\":[\"name\"],\"operator\":\"Equal\"}" ) );
		assertThrows( SQLException.class, () -> condition( "{\"path\":[\"name\"],\"operator\":\"Matches\",\"valueText\":\"x\"}" ) );
	}
}
