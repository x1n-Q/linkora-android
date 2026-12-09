import importlib.metadata
import sys

from flask import Flask, jsonify, request


app = Flask(__name__)


@app.get("/health")
def health():
    return jsonify(framework="flask", version=importlib.metadata.version("Flask"))


@app.post("/echo")
def echo():
    body = request.get_json(force=True)
    return jsonify(message=body["message"])


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=int(sys.argv[1]), use_reloader=False, threaded=True)
