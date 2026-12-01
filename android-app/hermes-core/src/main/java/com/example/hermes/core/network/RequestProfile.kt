package com.example.hermes.core.network

/** Overrides only the profile of one request; it never changes the signed-in user's current profile. */
data class RequestProfile(val name: String)
