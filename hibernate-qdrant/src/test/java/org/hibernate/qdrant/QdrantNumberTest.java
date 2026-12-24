/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.Session;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.qdrant.internal.QdrantNativeQueryInterpreter;
import org.hibernate.qdrant.jdbc.QdrantGet;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests the equality of numbers. A match of Qdrant only matches integer payload values,
 * so the equality with a column that holds floating point values is translated to a range.
 */
@DomainModel(annotatedClasses = QdrantNumberTest.Measure.class)
@SessionFactory
@ServiceRegistry(
		settings = @Setting(name = AvailableSettings.NATIVE_IGNORE_JDBC_PARAMETERS, value = "true"),
		services = @ServiceRegistry.Service(role = NativeQueryInterpreter.class, impl = QdrantNativeQueryInterpreter.class)
)
@RequiresDialect(value = QdrantDialect.class)
public class QdrantNumberTest {

	@BeforeEach
	public void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			em.persist( new Measure( 1L, 3, 3.0, new BigDecimal( "3" ), new Double[] { 3.0, 1.5 } ) );
			em.persist( new Measure( 2L, 4, 4.5, new BigDecimal( "4.50" ), new Double[] { 4.0 } ) );
			em.persist( new Measure( 3L, null, null, null, null ) );
		} );
	}

	@AfterEach
	public void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testEquality(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( 1L ), ids( em, "m.count = 3" ) );
			// An integer matches the value of a floating point or decimal column
			assertEquals( List.of( 1L ), ids( em, "m.amount = 3" ) );
			assertEquals( List.of( 1L ), ids( em, "m.amount = 3.0" ) );
			assertEquals( List.of( 2L ), ids( em, "m.amount = 4.5" ) );
			assertEquals( List.of( 1L ), ids( em, "m.price = 3" ) );
			assertEquals( List.of( 2L ), ids( em, "m.price = 4.5" ) );
			assertEquals( List.of( 2L ), em.createSelectionQuery( "select m.id from Measure m where m.amount = :amount", Long.class )
					.setParameter( "amount", 4.5 ).getResultList() );
			assertEquals( List.of( 3L ), em.createSelectionQuery(
					"select m.id from Measure m where m.amount is not distinct from :amount", Long.class )
					.setParameter( "amount", null, Double.class ).getResultList() );
			assertEquals( List.of( 2L ), ids( em, "m.amount <> 3" ) );
			assertEquals( List.of( 2L ), ids( em, "m.count <> 3" ) );
		} );
	}

	@Test
	public void testInList(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( 1L, 2L ), ids( em, "m.count in (3, 4)" ) );
			assertEquals( List.of( 1L, 2L ), ids( em, "m.amount in (3, 4.5)" ) );
			assertEquals( List.of( 1L ), ids( em, "m.amount in (3, 7)" ) );
			assertEquals( List.of( 2L ), ids( em, "m.amount not in (3, 7)" ) );
		} );
	}

	@Test
	public void testArray(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( 1L ), ids( em, "array_contains(m.amounts, 3.0)" ) );
			assertEquals( List.of( 1L ), ids( em, "array_contains(m.amounts, 1.5)" ) );
			assertEquals( List.of( 1L, 2L ), em.createSelectionQuery(
					"select m.id from Measure m where array_intersects(m.amounts, :amounts)", Long.class )
					.setParameter( "amounts", new Double[] { 1.5, 4.0 } ).getResultList().stream().sorted().toList() );
		} );
	}

	@Test
	public void testNativeMatch(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			// A match has the meaning that it has in Qdrant: an integer only matches integer payload values
			assertEquals( List.of( 1L ), matching( em, "{\"key\":\"count\",\"match\":{\"value\":3}}" ) );
			assertEquals( List.of(), matching( em, "{\"key\":\"amount\",\"match\":{\"value\":3}}" ) );
			assertEquals( List.of(), matching( em, "{\"key\":\"amount\",\"match\":{\"any\":[3,4]}}" ) );
			assertEquals( List.of( 1L, 2L ), matching( em, "{\"key\":\"count\",\"match\":{\"any\":[3,4]}}" ) );
			// Qdrant does not accept a number that is not an integer, so it is matched through a range
			assertEquals( List.of( 2L ), matching( em, "{\"key\":\"amount\",\"match\":{\"value\":4.5}}" ) );
			// The additional operators match integer and floating point values alike
			assertEquals( List.of( 2L, 3L ), matching( em, "{\"key\":\"amount\",\"match\":{\"not_any\":[3]}}" ) );
		} );
	}

	private static List<Long> ids(Session em, String predicate) {
		return em.createSelectionQuery( "select m.id from Measure m where " + predicate, Long.class ).getResultList()
				.stream().sorted().toList();
	}

	/**
	 * The ids of the measures that the given Qdrant filter matches.
	 */
	private static List<Long> matching(Session em, String filter) {
		final QdrantGet query = new QdrantGet( "Measure" );
		query.addField( QdrantJsonHelper.ID_KEY );
		query.setWhere( filter );
		return em.createNativeQuery( QdrantJsonHelper.serializeDefinition( query ), Long.class ).getResultList()
				.stream().sorted().toList();
	}

	@Entity(name = "Measure")
	public static class Measure {

		@Id
		Long id;
		Integer count;
		Double amount;
		BigDecimal price;
		Double[] amounts;

		public Measure() {
		}

		public Measure(Long id, Integer count, Double amount, BigDecimal price, Double[] amounts) {
			this.id = id;
			this.count = count;
			this.amount = amount;
			this.price = price;
			this.amounts = amounts;
		}
	}
}
