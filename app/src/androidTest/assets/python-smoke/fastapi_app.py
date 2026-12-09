import importlib.metadata
import sys

import uvicorn
from fastapi import FastAPI
from pydantic import BaseModel


class EchoRequest(BaseModel):
    message: str


app = FastAPI()


@app.get("/health")
def health():
    return {
        "framework": "fastapi",
        "version": importlib.metadata.version("fastapi"),
    }


@app.post("/echo")
def echo(body: EchoRequest):
    return {"message": body.message}


if __name__ == "__main__":
    uvicorn.run(app, host="127.0.0.1", port=int(sys.argv[1]), log_level="error", access_log=False)
