// SPDX-License-Identifier: GPL-2.0-or-later
// Compile-only stand-in for portable tests. Android builds use the existing AndroidX annotation.
package androidx.annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
@Retention(RetentionPolicy.CLASS)
public @interface Keep { }
