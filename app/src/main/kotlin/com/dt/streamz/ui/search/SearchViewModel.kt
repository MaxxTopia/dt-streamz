package com.dt.streamz.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dt.streamz.data.CatalogVisibility
import com.dt.streamz.data.SearchResult
import com.dt.streamz.data.mergeCatalogSearchResults
import com.dt.streamz.scraper.Provider
import com.dt.streamz.scraper.ProviderRegistry
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState
    data class Loaded(val results: List<SearchResult>) : SearchState
    data class Error(val message: String) : SearchState
}

class SearchViewModel(
    private val registry: ProviderRegistry,
    // Category tabs can filter by both media kind and provider. This matters
    // because YouTube video metadata can be reported as Movie even though it
    // does not belong in the Movies catalog tab.
    private val resultFilter: (SearchResult) -> Boolean = { true },
    // The global catalog must not even query YouTube. YouTube has its own tab
    // and its video-shaped Movie results are not catalog titles.
    private val providerFilter: (Provider) -> Boolean = { true },
    // Private sessions may deliberately reveal search-only catalog records in
    // explicit results. Browse and recommendation callers never use this flag.
    private val allowSearchOnly: Boolean = false,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<SearchState>(SearchState.Idle)
    val state: StateFlow<SearchState> = _state.asStateFlow()

    private var activeJob: Job? = null

    init {
        observeQuery()
    }

    @OptIn(FlowPreview::class)
    private fun observeQuery() {
        viewModelScope.launch {
            _query
                .debounce(400)
                .filter { it.length >= 2 }
                .collect { run(it) }
        }
    }

    fun onQueryChange(q: String) {
        _query.value = q
        if (q.isBlank()) {
            activeJob?.cancel()
            _state.value = SearchState.Idle
        }
    }

    fun onSubmit() {
        val q = _query.value.trim()
        if (q.length >= 2) run(q)
    }

    private fun run(q: String) {
        activeJob?.cancel()
        _state.value = SearchState.Loading
        activeJob = viewModelScope.launch {
            val providers: List<Provider> = registry.all.filter(providerFilter)
            // The private `xxx` unlock is a real provider fan-out: the
            // provider's bare xxx query is often too broad or returns no
            // canonical rows, so also ask it for each curated title. These
            // are still ordinary provider searches — no synthetic playback
            // records or hard-coded stream URLs are introduced.
            val queries = (listOf(q) + CatalogVisibility.privateAdultSearchQueries(q, allowSearchOnly))
                .distinctBy { it.lowercase() }
            val requests = providers.flatMap { provider ->
                queries.map { query -> provider to query }
            }
            // Query every provider/title pair in parallel — serial was N
            // round-trips stacked end to end. A provider that throws
            // contributes nothing rather than failing the whole search.
            val outcomes = requests
                .map { (provider, query) -> async { runCatching { provider.search(query) } } }
                .awaitAll()
            val merged = mergeCatalogSearchResults(
                CatalogVisibility.filterExplicitSearch(
                    q,
                    outcomes.mapNotNull { it.getOrNull() }.flatten().filter(resultFilter),
                    allowSearchOnly = allowSearchOnly,
                ),
            )
            // Distinguish "nobody had a match" (Loaded, empty -> "No results")
            // from "every source errored" (Error -> tells the user it's a
            // connection problem, not an empty catalog).
            val allFailed = requests.isNotEmpty() && outcomes.all { it.isFailure }
            _state.value = if (allFailed) {
                SearchState.Error("couldn't reach any source — check the box's connection")
            } else {
                SearchState.Loaded(merged)
            }
        }
    }

    class Factory(
        private val registry: ProviderRegistry,
        private val resultFilter: (SearchResult) -> Boolean = { true },
        private val providerFilter: (Provider) -> Boolean = { true },
        private val allowSearchOnly: Boolean = false,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SearchViewModel(registry, resultFilter, providerFilter, allowSearchOnly) as T
    }
}
