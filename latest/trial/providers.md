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
nvidia/nemotron-3.5-bolt-e4b tools → -1 no answer (SocketTimeoutException)
google/gemma-3-12b-it tools → 404 {"status":404,"title":"Not Found","detail":"Function 'ee47df99-c92b-4dc9-b3a7-f3fb0f087b73': Not found for account 'd1xZ21MboDNry5nZM49_tBXnxqKd2dQMxKkiWDYEFl0'"}
google/gemma-3-4b-it tools → 404 {"status":404,"title":"Not Found","detail":"Function 'c322f327-55a3-4af3-a91f-c757e2b8b135': Not found for account 'd1xZ21MboDNry5nZM49_tBXnxqKd2dQMxKkiWDYEFl0'"}
minimaxai/minimax-m3.1-flash tools → -1 no answer (SocketTimeoutException)
nvidia/nemotron-3-nano-omni-30b-a3b-reasoning tools → 200 ok, called the tool
nvidia/nemotron-3-ultra-550b-a55b tools → 200 ok, called the tool
nvidia/nemotron-3.5-decision-8b tools → 404 404 page not found

stepfun-ai/step-5-preview tools → -1 no answer (SocketTimeoutException)

### Speed with a real-sized step
nvidia/nemotron-3.5-super-vl-120b-a12b: 2377ms ✓, 1967ms ✓
qwen/qwen4-35b-a3b: 31312ms ✓, 31570ms ✓
nvidia/nemotron-3.5-lightning-30b-a3b: 1369ms ✓, 3763ms ✓
poolside/laguna-xs-2.1: 869ms ✓, 2584ms ✓

### A plan, thinking vs. not
nvidia/nemotron-3.5-super-vl-120b-a12b thinking: plan 18125ms ✗ (1024 tokens) · step 1829ms ✓ (120 tokens)
nvidia/nemotron-3.5-super-vl-120b-a12b no thinking: plan 12903ms ✓ (1024 tokens) · step 728ms ✓ (23 tokens)
qwen/qwen4-35b-a3b thinking: plan 38064ms ✓ (316 tokens) · step 38213ms ✗ (193 tokens)
qwen/qwen4-35b-a3b no thinking: plan 24923ms ✓ (73 tokens) · step 22616ms ✗ (30 tokens)
nvidia/nemotron-3.5-lightning-30b-a3b thinking: plan 16799ms ✗ (1024 tokens) · step 7629ms ✓ (258 tokens)
nvidia/nemotron-3.5-lightning-30b-a3b no thinking: plan 5785ms ✓ (69 tokens) · step 387ms ✓ (24 tokens)
poolside/laguna-xs-2.1 thinking: plan 1465ms ✓ (72 tokens) · step 1766ms ✓ (39 tokens)
poolside/laguna-xs-2.1 no thinking: plan 15386ms ✓ (63 tokens) · step 838ms ✓ (42 tokens)

## OpenRouter
models listed: 457 (402 say they use tools)
picked: nvidia/nemotron-3.5-super-vl:free, z-ai/glm-5.3:free, nvidia/nemotron-3.5-lightning:free
nvidia/nemotron-3.5-super-vl:free plain → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
nvidia/nemotron-3.5-super-vl:free tools → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
z-ai/glm-5.3:free plain → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
z-ai/glm-5.3:free tools → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
nvidia/nemotron-3.5-lightning:free plain → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit
nvidia/nemotron-3.5-lightning:free tools → 429 Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day: https://openrouter.ai/settings/credits?utm_source=api&utm_campaign=free_daily_limit

