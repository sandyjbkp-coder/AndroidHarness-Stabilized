import sys
import json

def main():
    payload = {"status": "active", "runtime": "Python Agent Core", "args": sys.argv[1:]}
    print(json.dumps(payload))

if __name__ == "__main__":
    main()
