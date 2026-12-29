"""Write synthetic PNGs beside a copy of the chooser fixture in a fresh directory."""
import argparse
from pathlib import Path
from struct import pack
from zlib import crc32, compress

def chunk(tag, data):
    return pack(">I",len(data))+tag+data+pack(">I",crc32(tag+data))

def tile(red,green,blue):
    row=b"\0"+bytes((red,green,blue,255))*4
    header=pack(">IIBBBBB",4,4,8,6,0,0,0)
    return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",header)+chunk(b"IDAT",compress(row*4))+chunk(b"IEND",b""))

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory",type=Path)
    out=parser.parse_args().directory
    out.mkdir(exist_ok=False)
    (out/"pixel.png").write_bytes(tile(22,123,98))
    (out/"second.png").write_bytes(tile(49,80,210))
    (out/"image-choice.html").write_bytes(Path(__file__).with_name("image-choice.html").read_bytes())
