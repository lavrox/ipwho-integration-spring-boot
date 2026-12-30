package com.lavrox.ipwho;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Lets through only visitors from the listed countries (and, unless {@link #blockUnknown()},
 * visitors whose country is unknown), on a controller or one of its handler methods. Rules
 * on the class and on the method both apply, as do rules on a superclass, an interface or
 * an overridden method.
 */
@Target({ ElementType.TYPE, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AllowCountries {

	/** @return two-letter country codes, at least one */
	String[] value();

	/** @return true to also refuse visitors whose country is unknown */
	boolean blockUnknown() default false;

	/** @return the status of a refusal, from 400 to 599 */
	int status() default 403;

}
