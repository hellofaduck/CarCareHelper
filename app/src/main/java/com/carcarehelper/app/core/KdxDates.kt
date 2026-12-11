package com.carcarehelper.app.core

import kotlinx.datetime.number
import java.time.LocalDate as JavaLocalDate
import kotlinx.datetime.LocalDate as KdxLocalDate

// java.time <-> kotlinx.datetime converters for the shared-core boundary:
// since the KMP migration, core/ (module :shared) speaks kotlinx.datetime,
// while :app and its tests stay on java.time. Only conversion lives here —
// call sites convert at the boundary and keep their own date handling
// untouched.

/** kotlinx.datetime date that the shared core API takes, same calendar day. */
fun JavaLocalDate.toKdx(): KdxLocalDate = KdxLocalDate(year, monthValue, dayOfMonth)

/** java.time date, same calendar day — maps shared core API results back. */
fun KdxLocalDate.toJava(): JavaLocalDate = JavaLocalDate.of(year, month.number, day)
