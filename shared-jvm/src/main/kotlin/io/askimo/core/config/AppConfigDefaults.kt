/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.config

/** The askimo.yml written on first launch; its values match [AppConfigData]'s defaults. */
internal val DEFAULT_CONFIG_YAML: String =
    """
    # Askimo application configuration
    # This file was auto-generated because none was found.

    embedding:
      max_chars_per_chunk: 3000
      chunk_overlap: 100

    retry:
      attempts: 4
      base_delay_ms: 150

    throttle:
      per_request_sleep_ms: 30

    indexing:
      max_file_bytes: 5000000
      concurrent_indexing_threads: 3
      supported_extensions: java,kt,kts,py,js,ts,jsx,tsx,go,rs,c,cpp,h,hpp,cs,rb,php,swift,scala,groovy,sh,bash,yaml,yml,json,xml,md,txt,gradle,properties,toml,pdf,docx,xlsx,pptx
      binary_extensions: png,jpg,jpeg,gif,svg,ico,webp,bmp,mp4,avi,mov,mkv,mp3,wav,ogg,flac,zip,tar,gz,7z,rar,exe,dll,so,dylib,bin,db,sqlite,doc,xls,ppt,ttf,otf,woff,woff2,class,jar,pyc,icns
      exclude_file_names: .DS_Store,Thumbs.db,desktop.ini,package-lock.json,yarn.lock,pnpm-lock.yaml,poetry.lock,Gemfile.lock,.project,.classpath,.factorypath
      common_excludes: .git/,.svn/,.hg/,.idea/,.vscode/,.DS_Store,*.log,*.tmp,*.temp,*.swp,*.bak,.history/,.venv/,__pycache__/,.pytest_cache/,.mypy_cache/,.ruff_cache/,.tox/,.nox/,.nyc_output/,.terraform/
      filters:
        gitignore: true
        dockerignore: false
        projecttype: true
        binary: true
        filesize: true
        custom: true

    chat:
      max_tokens: 8000
      default_response_ai_locale:

    memory:
      mode: BALANCED
      summarization_threshold: 0.40
      protected_recent_turns: 6
      summarization_prune_fraction: 0.65
      max_key_facts: 30
      max_main_topics: 15
      max_summary_length: 2000
      memory_budget_fraction: 0.40

    rag:
      vector_search_max_results: 20
      vector_search_min_score: 0.3
      hybrid_max_results: 15
      rank_fusion_constant: 60
      use_absolute_path_in_citations: true

    models:
      max_tool_calling_round_trips: 50
      request_timeout_in_seconds: 600
      tool_approval_timeout_ms: 120000

    proxy:
      type: NONE
      host:
      port: 8080
      username:
      password:

    developer:
      enabled: true
      active: false

    analytics:
      opted_in: false
      endpoint: https://analytics.askimo.chat/ingest

    web_search:
      backend: DUCKDUCKGO
      searxng_endpoint: https://searx.be
      brave_api_key:
      tavily_api_key:
      serply_api_key:
      enabled: true

    voice:
      enabled: true
      stt_provider: LOCAL_WHISPER_FFM
      tts_provider: SYSTEM
      stt_model: whisper-1
      tts_model: tts-1
      tts_voice: alloy
      tts_speed: 1.0
      use_provider_key_for_voice: true
      open_ai_api_key:
      local_stt_endpoint: http://localhost:8081
      local_tts_endpoint: http://localhost:5000
      open_ai_tts_voices:
        - alloy
        - ash
        - coral
        - echo
        - fable
        - onyx
        - nova
        - sage
        - shimmer
        - verse

    suggestions:
      ai_extraction_enabled: false

    editor:
      soft_wrap_extensions: [md, txt, rst, adoc]

    git_status:
      enabled: true
      max_concurrent_processes: 2
      command_timeout_millis: 5000

    workspace_search:
      max_results: 20000
      max_matches_per_file: 1000
      debounce_millis: 300
      extra_exclude_globs: []
      max_concurrent_scans: 4
      regex_timeout_millis_per_file: 2000

    context:
      current_instance_id: ""
      provider_instances: []

    current_locale:
    """.trimIndent()
