import ctypes,sys,os,glob
class I(ctypes.Structure): _fields_=[("n",ctypes.c_char_p),("v",ctypes.c_char_p),("e",ctypes.c_char_p),("f",ctypes.c_bool),("b",ctypes.c_bool)]
p=sys.argv[1]; l=ctypes.CDLL(p,mode=os.RTLD_LAZY); i=I(); l.retro_get_system_info(ctypes.byref(i)); print(os.path.basename(p)[:-12],i.n.decode(),sep="\t"); sys.stdout.flush(); os._exit(0)
