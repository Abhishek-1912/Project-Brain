import os
from collections.abc import Callable

from .gemini import get_gemini_provider
from .groq import get_groq_provider
from .provider import AiProvider, ProviderError

_PROVIDERS = {"gemini": get_gemini_provider, "groq": get_groq_provider}


def get_provider() -> AiProvider:
    """Chooses the AI provider from AI_PROVIDER, defaulting to Gemini, so business logic never names one."""
    factory = _PROVIDERS.get((os.environ.get("AI_PROVIDER") or "gemini").strip().lower())
    if factory is None:
        raise ProviderError("PROVIDER_ERROR")
    return factory()


def get_provider_for(provider: str, model: str) -> AiProvider:
    """The provider and model an agent setup names. A provider without a configured key is refused."""
    factory = _PROVIDERS.get(provider)
    if factory is None or not model:
        raise ProviderError("PROVIDER_ERROR")
    return factory(model)


def provider_factory() -> Callable[[str, str], AiProvider]:
    """For routes whose request names the provider, so tests can replace it."""
    return get_provider_for
