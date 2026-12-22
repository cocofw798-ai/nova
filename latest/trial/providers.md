# Backup brains

## NVIDIA
models listed: 33 (0 say they use tools)
picked: nvidia/nemotron-3.5-super-vl-120b-a12b, qwen/qwen4-35b-a3b, nvidia/nemotron-3.5-lightning-30b-a3b, poolside/laguna-xs-2.1, z-ai/glm-5.3-flash, moonshotai/kimi-k3.1-pro, nvidia/nemotron-3.5-bolt-e4b
nvidia/nemotron-3.5-super-vl-120b-a12b tools → 200 ok, called the tool
qwen/qwen4-35b-a3b tools → 200 ok, called the tool
nvidia/nemotron-3.5-lightning-30b-a3b tools → 200 ok, called the tool
poolside/laguna-xs-2.1 tools → 200 ok, called the tool
z-ai/glm-5.3-flash tools → -1 no answer (SocketTimeoutException)
moonshotai/kimi-k3.1-pro tools → -1 no answer (SocketTimeoutException)
nvidia/nemotron-3.5-bolt-e4b tools → 502 {"type":"about:blank","title":"Bad Gateway","status":502,"detail":"Upstream request failed."}

google/gemma-3-12b-it tools → 404 {"status":404,"title":"Not Found","detail":"Function 'ee47df99-c92b-4dc9-b3a7-f3fb0f087b73': Not found for account 'd1xZ21MboDNry5nZM49_tBXnxqKd2dQMxKkiWDYEFl0'"}
google/gemma-3-4b-it tools → 404 {"status":404,"title":"Not Found","detail":"Function 'c322f327-55a3-4af3-a91f-c757e2b8b135': Not found for account 'd1xZ21MboDNry5nZM49_tBXnxqKd2dQMxKkiWDYEFl0'"}
minimaxai/minimax-m3.1-flash tools → -1 no answer (SocketTimeoutException)
nvidia/nemotron-3-nano-omni-30b-a3b-reasoning tools → 200 ok, called the tool
nvidia/nemotron-3-ultra-550b-a55b tools → 200 ok, called the tool
nvidia/nemotron-3.5-decision-8b tools → 404 404 page not found

stepfun-ai/step-5-preview tools → -1 no answer (SocketTimeoutException)

### Speed with a real-sized step
nvidia/nemotron-3.5-super-vl-120b-a12b: 5119ms ✓, 1914ms ✓
qwen/qwen4-35b-a3b: 7937ms ✓, 12675ms ✓
nvidia/nemotron-3.5-lightning-30b-a3b: 1594ms ✓, 2150ms ✓
poolside/laguna-xs-2.1: 875ms ✓, 722ms ✓

### A plan, thinking vs. not
nvidia/nemotron-3.5-super-vl-120b-a12b thinking: plan 13471ms ✓ (828 tokens) · step 2205ms ✓ (120 tokens)
nvidia/nemotron-3.5-super-vl-120b-a12b no thinking: plan 1885ms ✓ (68 tokens) · step error 502 {"type":"about:blank","title":"Bad Gateway","status":502,"detail":"Upstream requ
qwen/qwen4-35b-a3b thinking: plan 5460ms ✓ (282 tokens) · step error -1 no answer (SocketTimeoutException)
qwen/qwen4-35b-a3b no thinking: plan 13684ms ✓ (375 tokens) · step 8012ms ✗ (31 tokens)
nvidia/nemotron-3.5-lightning-30b-a3b thinking: plan 13282ms ✗ (1024 tokens) · step 2402ms ✓ (185 tokens)
nvidia/nemotron-3.5-lightning-30b-a3b no thinking: plan 666ms ✓ (67 tokens) · step 493ms ✓ (24 tokens)
poolside/laguna-xs-2.1 thinking: plan 3370ms ✓ (72 tokens) · step 4763ms ✓ (42 tokens)
poolside/laguna-xs-2.1 no thinking: plan 1853ms ✓ (66 tokens) · step 5771ms ✓ (39 tokens)

## OpenRouter
models listed: 456 (401 say they use tools)
picked: nvidia/nemotron-3.5-super-vl:free, z-ai/glm-5.3:free, nvidia/nemotron-3.5-lightning:free
nvidia/nemotron-3.5-super-vl:free plain → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
nvidia/nemotron-3.5-super-vl:free tools → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
z-ai/glm-5.3:free plain → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
z-ai/glm-5.3:free tools → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
nvidia/nemotron-3.5-lightning:free plain → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
nvidia/nemotron-3.5-lightning:free tools → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit

