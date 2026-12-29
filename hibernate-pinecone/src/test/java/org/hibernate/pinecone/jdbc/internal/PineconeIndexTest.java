/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import com.google.gson.JsonParser;
import org.hibernate.pinecone.jdbc.PineconeAdd;
import org.hibernate.pinecone.jdbc.PineconeCreateIndex;
import org.hibernate.pinecone.jdbc.PineconeGet;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.PineconeNumberValue;
import org.hibernate.pinecone.jdbc.PineconeStringValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests how the driver creates and describes indexes for the two APIs of Pinecone as of the API version 2026-07,
 * against {@link FakePineconeServer}.
 */
public class PineconeIndexTest {

	private FakePineconeServer server;

	@BeforeEach
	public void setUp() throws IOException {
		server = new FakePineconeServer();
	}

	@AfterEach
	public void tearDown() {
		server.close();
	}

	private Connection connect(String parameters) throws SQLException {
		return new PineconeDriver().connect(
				"jdbc:pinecone://" + server.host() + "?secure=false&indexCache=false" + parameters,
				new Properties()
		);
	}

	private static String createIndex(String name) {
		final PineconeCreateIndex definition = new PineconeCreateIndex( name );
		definition.setDimension( 3 );
		definition.setMetric( "euclidean" );
		return PineconeJsonHelper.serializeDefinition( definition );
	}

	@Test
	public void testVectorIndexWithSchema() throws SQLException {
		try ( Connection connection = connect( "&api=vectors&apiVersion=2026-10&cloud=gcp&region=europe-west4" );
				Statement statement = connection.createStatement() ) {
			statement.execute( createIndex( "vectors" ) );
		}
		final FakePineconeServer.Request request = server.requests().get( 0 );
		assertEquals( "2026-10", request.apiVersion() );
		// An index for the Vectors API has a dense vector with a reserved name
		assertEquals(
				JsonParser.parseString( """
						{
							"name": "vectors",
							"deployment": { "deployment_type": "managed", "cloud": "gcp", "region": "europe-west4" },
							"schema": { "fields": { "_values": { "type": "dense_vector", "dimension": 3, "metric": "euclidean" } } }
						}
						""" ),
				request.body()
		);
	}

	@Test
	public void testDocumentIndexWithDefaultVectorField() throws SQLException {
		try ( Connection connection = connect( "" ); Statement statement = connection.createStatement() ) {
			statement.execute( createIndex( "documents" ) );
			final PineconeAdd add = new PineconeAdd( "documents" );
			final var record = add.addRecord();
			record.put( "#id", new PineconeNumberValue( 1 ) );
			record.put( "title", new PineconeStringValue( "Hibernate" ) );
			record.put( "#embedding", PineconeJsonHelper.parseValue( "[1,2,3]" ) );
			assertEquals( 1, statement.executeUpdate( PineconeJsonHelper.serializeDefinition( add ) ) );
			// The reserved name of the driver refers to the dense vector field of the index
			assertTrue( server.document( "documents", "1" ).has( PineconeCreateIndex.DEFAULT_VECTOR_FIELD ) );
			final PineconeGet get = new PineconeGet( "documents" );
			get.addField( "#id" );
			get.addField( "title" );
			get.addField( "#embedding" );
			try ( ResultSet resultSet = statement.executeQuery( PineconeJsonHelper.serializeDefinition( get ) ) ) {
				assertTrue( resultSet.next() );
				assertEquals( "1", resultSet.getString( 1 ) );
				assertEquals( "Hibernate", resultSet.getString( 2 ) );
				assertArrayEquals( new float[] { 1, 2, 3 }, (float[]) resultSet.getArray( 3 ).getArray() );
				assertFalse( resultSet.next() );
			}
		}
	}

	@Test
	public void testApiDoesNotMatchIndex() throws SQLException {
		try ( Connection connection = connect( "&api=vectors&apiVersion=2026-10" );
				Statement statement = connection.createStatement() ) {
			statement.execute( createIndex( "vectors" ) );
		}
		try ( Connection connection = connect( "" ); Statement statement = connection.createStatement() ) {
			statement.execute( createIndex( "documents" ) );
			final String message = assertThrows(
					SQLException.class,
					() -> statement.executeQuery( PineconeJsonHelper.serializeDefinition( new PineconeGet( "vectors" ) ) )
			).getMessage();
			assertTrue( message.contains( "is a vector index, which requires the URL parameter api=vectors" ), message );
		}
		try ( Connection connection = connect( "&api=vectors" ); Statement statement = connection.createStatement() ) {
			final String message = assertThrows(
					SQLException.class,
					() -> statement.executeQuery( PineconeJsonHelper.serializeDefinition( new PineconeGet( "documents" ) ) )
			).getMessage();
			assertTrue( message.contains( "is a document index, which requires the URL parameter api=documents" ), message );
		}
	}

	@Test
	public void testMissingIndex() throws SQLException {
		try ( Connection connection = connect( "" ); Statement statement = connection.createStatement() ) {
			final String message = assertThrows(
					SQLException.class,
					() -> statement.executeQuery( PineconeJsonHelper.serializeDefinition( new PineconeGet( "missing" ) ) )
			).getMessage();
			assertTrue( message.contains( "404" ), message );
		}
	}
}
