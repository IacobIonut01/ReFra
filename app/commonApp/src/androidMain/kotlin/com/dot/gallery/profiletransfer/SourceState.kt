/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

/** Destination events never authorize source deletion. */
enum class SourceState { AWAITING_DESTINATION, AWAITING_USER_CONFIRMATION, DELETION_REQUESTED,
    COMPLETED_USER_CONFIRMED, CANCELLED }
