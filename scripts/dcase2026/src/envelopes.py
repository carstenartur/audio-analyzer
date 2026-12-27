import io
import wave


def read_pcm(archive, path):
    with wave.open(io.BytesIO(archive.read(path))) as stream:
        if (stream.getframerate(), stream.getsampwidth(), stream.getnchannels()) != (
            16000,
            2,
            2,
        ):
            raise ValueError(path)
        data = stream.readframes(stream.getnframes())
        if len(data) != 4 * stream.getnframes():
            raise ValueError("Incomplete WAV")
        return data
