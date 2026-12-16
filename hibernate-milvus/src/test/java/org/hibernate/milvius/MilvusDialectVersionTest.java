/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.milvius;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.milvus.MilvusDialect;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class MilvusDialectVersionTest {

	@Test
	void parsesVersionWithVPrefix() {
		assertVersion( "v2.6.26", 2, 6, 26 );
	}

	@Test
	void parsesPlainVersion() {
		assertVersion( "2.6.26", 2, 6, 26 );
	}

	@Test
	void parsesVersionWithSuffix() {
		assertVersion( "v2.6.26-rc1", 2, 6, 26 );
		assertVersion( "2.5.4-hotfix", 2, 5, 4 );
	}

	@Test
	void parsesMajorMinorOnly() {
		assertVersion( "v3.0", 3, 0, 0 );
	}

	@Test
	void fallsBackToMinimumVersion() {
		assertVersion( null, 2, 5, 0 );
		assertVersion( "garbage", 2, 5, 0 );
	}

	private static void assertVersion(String string, int major, int minor, int micro) {
		final DatabaseVersion version = MilvusDialect.parseVersion( string );
		assertEquals( major, version.getMajor() );
		assertEquals( minor, version.getMinor() );
		assertEquals( micro, version.getMicro() );
	}
}
