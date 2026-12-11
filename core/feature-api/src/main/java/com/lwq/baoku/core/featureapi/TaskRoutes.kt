package com.lwq.baoku.core.featureapi

/**
 * Navigation contract for the tasks feature, kept here so entry points outside the
 * feature module (system notifications, calendar day view, tests) can build a target
 * without depending on `:feature:tasks`.
 */

/** Route pattern of the detail destination; also what Navigation reports as `route`. */
const val TaskDetailRoutePattern = "tasks/detail/{taskId}"

/** Concrete route to open one task inside the app graph. */
fun taskDetailRoute(id: Long): String = "tasks/detail/$id"

/**
 * Deep link pattern of the same destination. Must stay in sync with the `VIEW` intent
 * filter declared on `MainActivity`; registered in the graph so Navigation resolves it.
 */
const val TaskDetailDeepLinkPattern = "lwq://task/{taskId}"

/** Concrete `lwq://` URI opening one task from outside the app. */
fun taskDetailDeepLink(id: Long): String = "lwq://task/$id"
