from echo_worker import __version__


def test_package_importable() -> None:
    assert __version__ == "0.1.0"


def test_subpackages_importable() -> None:
    import echo_worker.asr
    import echo_worker.diarize
    import echo_worker.embed
    import echo_worker.summarize

    for mod in (echo_worker.asr, echo_worker.diarize, echo_worker.embed, echo_worker.summarize):
        assert mod.__doc__ is not None
