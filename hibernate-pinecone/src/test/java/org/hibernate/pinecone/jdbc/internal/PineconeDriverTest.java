/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc.internal;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.pinecone.PineconeDialect;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the selection of the API and its version through the JDBC URL, which needs no Pinecone server.
 */
public class PineconeDriverTest {

	private final PineconeDriver driver = new PineconeDriver();

	@Test
	public void testDocumentsApiIsDefault() throws SQLException {
		try ( Connection connection = driver.connect( "jdbc:pinecone://localhost", new Properties() ) ) {
			assertEquals( "2026-10", connection.getMetaData().getDatabaseProductVersion() );
		}
		try ( Connection connection = driver.connect( "jdbc:pinecone://localhost?api=vectors", new Properties() ) ) {
			assertEquals( "2026-04", connection.getMetaData().getDatabaseProductVersion() );
		}
	}

	/**
	 * The API version is the version of the database, with the year as major and the month as minor version.
	 */
	@Test
	public void testDatabaseVersion() throws SQLException {
		try ( Connection connection = driver.connect( "jdbc:pinecone://localhost", new Properties() ) ) {
			assertEquals( 2026, connection.getMetaData().getDatabaseMajorVersion() );
			assertEquals( 10, connection.getMetaData().getDatabaseMinorVersion() );
		}
		final DatabaseVersion version = PineconeDialect.parseVersion( "2026-04" );
		assertEquals( 2026, version.getDatabaseMajorVersion() );
		assertEquals( 4, version.getDatabaseMinorVersion() );
	}

	@Test
	public void testInvalidApi() {
		assertInvalid( "jdbc:pinecone://localhost?api=records", "Unsupported value [records] for the URL parameter api" );
	}

	@Test
	public void testInvalidDeleteByFilter() {
		assertInvalid( "jdbc:pinecone://localhost?deleteByFilter=true", "Unsupported value [true] for the URL parameter deleteByFilter" );
	}

	@Test
	public void testInvalidApiVersion() {
		assertInvalid( "jdbc:pinecone://localhost?api=vectors&apiVersion=latest", "Unsupported value [latest] for the URL parameter apiVersion" );
		// A version that the driver does not know yet
		assertInvalid( "jdbc:pinecone://localhost?api=vectors&apiVersion=2099-01", "Unsupported value [2099-01] for the URL parameter apiVersion" );
		// The Documents API was introduced with 2026-07
		assertInvalid( "jdbc:pinecone://localhost?api=documents&apiVersion=2026-04", "The Documents API requires the API version 2026-07" );
	}

	private void assertInvalid(String url, String expectedMessage) {
		final String message = assertThrows( SQLException.class, () -> driver.connect( url, new Properties() ) ).getMessage();
		assertTrue( message.contains( expectedMessage ), message );
	}
}
