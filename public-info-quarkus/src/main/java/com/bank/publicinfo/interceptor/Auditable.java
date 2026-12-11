package com.bank.publicinfo.interceptor;

import jakarta.enterprise.util.Nonbinding;
import jakarta.interceptor.InterceptorBinding;
import java.lang.annotation.*;

@InterceptorBinding
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Inherited
public @interface Auditable {
    /** "CREATE" или "UPDATE" */
    @Nonbinding
    String operation() default "CREATE";
}


