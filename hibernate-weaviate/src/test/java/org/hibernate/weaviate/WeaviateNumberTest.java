/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.Session;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.weaviate.internal.WeaviateNativeQueryInterpreter;
import org.hibernate.weaviate.jdbc.WeaviateGet;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;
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
 * Tests the equality of numbers. A condition of Weaviate has a typed value,
 * which is determined by the column that the condition refers to.
 */
@DomainModel(annotatedClasses = WeaviateNumberTest.Measure.class)
@SessionFactory
@ServiceRegistry(
		settings = @Setting(name = AvailableSettings.NATIVE_IGNORE_JDBC_PARAMETERS, value = "true"),
		services = @ServiceRegistry.Service(role = NativeQueryInterpreter.class, impl = WeaviateNativeQueryInterpreter.class)
)
@RequiresDialect(value = WeaviateDialect.class)
public class WeaviateNumberTest {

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
	public void testNativeCondition(SessionFactoryScope scope) {
		scope.inTransaction( em -> {
			assertEquals( List.of( 1L ), matching( em, "{\"path\":[\"count\"],\"operator\":\"Equal\",\"valueInt\":3}" ) );
			assertEquals( List.of( 1L ), matching( em, "{\"path\":[\"amount\"],\"operator\":\"Equal\",\"valueNumber\":3}" ) );
			assertEquals( List.of( 2L ), matching( em, "{\"path\":[\"amount\"],\"operator\":\"Equal\",\"valueNumber\":4.5}" ) );
			assertEquals( List.of( 1L, 2L ), matching( em, "{\"path\":[\"count\"],\"operator\":\"ContainsAny\",\"valueInt\":[3,4]}" ) );
			// A negative condition also matches an object without a value
			assertEquals( List.of( 2L, 3L ), matching( em, "{\"path\":[\"amount\"],\"operator\":\"NotEqual\",\"valueNumber\":3}" ) );
		} );
	}

	private static List<Long> ids(Session em, String predicate) {
		return em.createSelectionQuery( "select m.id from Measure m where " + predicate, Long.class ).getResultList()
				.stream().sorted().toList();
	}

	/**
	 * The ids of the measures that the given Weaviate filter matches.
	 */
	private static List<Long> matching(Session em, String filter) {
		final WeaviateGet query = new WeaviateGet( "Measure" );
		query.addField( WeaviateJsonHelper.ID_KEY );
		query.setWhere( filter );
		return em.createNativeQuery( WeaviateJsonHelper.serializeDefinition( query ), Long.class ).getResultList()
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
