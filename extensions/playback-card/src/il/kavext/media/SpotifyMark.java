package il.kavext.media;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

/** Official Spotify white logo from the Spotify Newsroom media kit. */
final class SpotifyMark {
    static final Bitmap WHITE = decode();
    private static Bitmap decode() {
        byte[] bytes = Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAARgAAABNCAYAAAB9unt8AAAY20lEQVR4nO2debxd47nHv0+cCJJI0FJR1E2q5qmKmmOWqhp6tSlK" +
            "S4uiWm5VbrkobdXUS9VYmmhRtKmxCK4Eac01RU1BglaCjOfIeM7v/vGsnexzste89t7nHOv7+axPhr3W+z5retf7PqPRBCR9EtgQ" +
            "2BLYDPgsMARYFegPLF/ZFZgPzAXeB6YCrwDPAs8Br5rZR42UvaSkJDnWiE4kGbAxsCewO7A5sCawXI5m5wFvAU8C9wETzOzdfJKW" +
            "lJT0GCQNkXSCpEclzVd9+UDSrZIOkLRSs8+9pKSkTkjaQNKlkqbVeVAJ40VJJ0lardnXoqSkpCAkrSfpMkmzmzSwdOUNSSdK6t/s" +
            "a1NSUpIRSStI+pGk6U0dTsJ5RtKIZl+nkpKSlEj6gqSJTR5AktAu6Sq5BaukpKS7I9dzzGnqsJGelyTt3OxrV1JSEoKklSWNbvJA" +
            "kYc2Scc1+zqWlJR0QdJakiY0eYAoivMl5fHFKSkpiSCVo52kYcCfce/b3sJ1wHFmtrDZgpSU9DYSDzCShgJ3A5+rnzhN4/fAUWa2" +
            "qNmClJT0Jvok2UnSmsBYeufgAnA4cIk8pKGkpKQgYgcYSQOAG+ldy6JaHAec3mwhSkp6E7FfbEnXAEc3QJbuQDsw0sxubbYgJSW9" +
            "gcgBRtIxwJUNkqW78AGwk5m93GxBSkp6OqEDjKRNgUeAQY0Tp9swAdjbzBY0W5CSnoekvsAw/N2ZCbxuZu0521wR+BQwEJ9pzwCm" +
            "5223KUjqK2l8UzxTug+nNvs+VCPJJC0nKZFivqQ5SNpP0pOSFgTP0TxJf5O0d8b2dpD0W0mvSmqVtFjSQkkz5DF2l0jaoejzKIqa" +
            "Mxi5l+vlDZaluzEb2NbMXml0x5JWB7YCtgY2wLP9DQJa8K/XHOA94HU8u9+zwGQzU6NlLVmKpAOBm4G+NX5eABxsZncnbGtl4Hzg" +
            "KPy+R9EBnGxml6QQtzlI+pSkfzVkjtD9ubnB1353STdIei+lnG2S/i5plNwZsqTBSOov6eWY+/S8pBUStDVI0gMpn4HX1BMSrUn6" +
            "ZcoT680slrRTA675VpL+WpDMs+VT6s/WW+6SpUjaWlJHzL1plxTp7iFfCmeN8zuoUeeblE5LJElr48m0V8nYXjswC/gQT9L9Pm6V" +
            "mYVP69vwqeLiYP8WoB+e6Htg0O9qwCeDbTV8aVBrytko7gVG1Gv5IelYfCo8sOCmP8SnzdcX3O7HCkktQD8za4vZbzjwfwma3MHM" +
            "/hbRzj7AX8mWL/s+M9snw3F1o+va7hiSDy6teIb/l4AXgr+/BUwDZpvZ/DyCSeqHDy6rA+viXsQbB9tQ4BN52k/BHsB2wN+LbljS" +
            "6cA5RbcbsBpwIlAOMBmRe7Bfh1/Dm2J2n4pXwIhaArUC70T0Z8DJZE/GP1zSZmb2fMbj64ekwZLeTjgVu17S+mqSRUPSGpJ2knSK" +
            "pL9ImppxSpmUwl9SSUfUWWZJKnxQ/Lgg6YuS/hlcx0MT7G+Sbo65H9crIhxF0jBJHyW4r1Pk1qOjJB0p6UK5fkeSrij2ShSEpMMT" +
            "PrR3qZuZSuWD4y6SzpH0uIqvYDBT0qcLlHc9eRWEelMOMBmQ9G11ziv9jYTHDZGbpGvxsKQ1Yo7/RoJ7elutduRpaw+Rf3AHZzz1" +
            "wqleIsWO0nghtF+ZWUed5MmEmc3CneMmSDoTX0aNAA7ETb15c74MBvanONP9KfgSJo4OYBKuF3sT12O14PqpYXjxuqEkDFotiUZu" +
            "4fkF8IMsx5vZvyTtBRwB7IXf4+nAPcANCYoEbhTz+1Q86v/DGn3PB26RNBZ/T7sPktaVNDfB6DlfnrahRyB3TNtW0q/k08o8PKgC" +
            "oq0lfULJyrncIWlHSctHtLWSPCfyuXIzZVfKGUxCJK0jaVzIvUg0gylAhqtjnonLGiFH4Uj6VoIHXnIz3B7NljcLklaTT33DprBx" +
            "zJW0bgFy7J2gr4uVcjCTpzH9rtzjs0I5wCRA0nBJkyPuR6MGmGtjnouTGiFHkVSWSHsm3N+AkyQ9GGe2lcdjDMDNrwODv6+Im5z7" +
            "BW0tABbiZWBbg20u0Fp0hrlgWnmdpDG4ZegEYF+SL58GADsAU3KKEjcNngSMSmsWN7M5wNWS/gz8Nz7Nj3XqyoqkPo1cKstrW62A" +
            "LwfbgY/yWiqDdo/H3QSinNQale0wLq5oTkOkKJCW4MZtneKY/YDRks7BX7Z+wNp4AfsNgPVxs/KaeDH7AfiDEefLshg387UCMyRN" +
            "w83erwMvA68BU4IXKTNBcNh9wH1yJ7pTcP1KkhnDLnhunDysHPP7Y3mCLIOB9BRJjwGdnASDWdGuhOt/5gP3d+1fnrd4e2BvvK74" +
            "GsBykir1wR8DxpnZq1nl7oqktfDrvQuwCf489cfvUwcwW9LbwDPAQ8DENM+GPM/RhbhrRhw7ShK1n5H3zOzRoM0NAlnDeL5yjeSV" +
            "LVavFgnXp0WxnaQ5IXLUYpKZ/TPhvp2Q+/VE6QkfquiC5Kuag4P95wOPAmPMbAGStlA2q8scSZPk1RPrXXda8gCvqfJ18rmSRkga" +
            "kuXi1biYBytZNcqnlDNJuKQzYvq4q4hzCum7rzovobqyQF2WgfIl3SMJrs1cSX+QFPWCJZFxC/lS4f0EfVYzWdLZSvBMyM3BD6ds" +
            "P4zHqto9P2bf84P9TNKzBfUfxWPK8LxKGqpoc3mb3CkXSadLulfSnnJd7pby6q63SRqMpG/W8QTrzQfymI0fy93tM3v8Sjo5QX8z" +
            "JH0qax9BP8fE9DFf0jfz9BHRd1/5RyGMJXomSS2SzpOHS6RhlnzZkVa2gfIXtC1lf115W9J3IvrZR8n9vZLwSFXbv4jZ97xgP5NH" +
            "XNebdkk7ZrgXZ8W0e2Ww3y5y48cgSWfKjSmjJK0qnwRchqQL6nJqjWeRPHz9bElbZLioayu+iFyHpG3Stt2ln50TnEuHpLGS9lWB" +
            "dbWVbIBZW1IfSdckkDOKn6eQa6iyK9/D+J26XDtJqyh9IGkc3XmAkVznmOYZGSDp9Yj2Fih4v+QzlUPkPjivSfqKpHskXRS081wf" +
            "ek8i7xZgS+B/gMfl+WyOVvJSsW34+jEKAz6TXUTAfVpC3cWr+jkQj0l5JriRIyQl8Z3JywLgJ+RPkzpK0slxO0laHz/PL+bsrytH" +
            "Ajep8yDTQnzqg97G/gqWMwnZl2hd0ANm9mzw91WBybihRMBpeFKsG8ysFVjYB1fQ1os2PG/Ja7gy7lHggS7bo8Fvrwb7tpLfUWh5" +
            "XDl4DfAP+Sxtg5hjNsYvWBy5PHrNbDZwQ4pD1geOx0vGPC/pFrlbwX/kkSOE+cCXKS75+c8khQ4cwYB5C36O9eDLwBWqr+d5Vt+o" +
            "RlWwGAwk9UQ2IHR5GVDtbDoHWAd/X1uBs/F3r0PSQKClhWKCBj8E3gD+GWyvA2/jXoyzgY+AhWFmzeDE+uFm7EGBTGvjI+mGuHVq" +
            "KG69SMtawH8Bx0r6E3Cpmf2jS/8D8KDDJAqxLDJ05WLgEGC9lMcNAf4z2ObKFYy3Anea2XsFyLUS8DP8IanFHGAR7nYQ6gBYxQrA" +
            "BZKGh9ScugC3SiVlJj4IVtwfknA4MBG4Cn8R2ln2Axb3skd98BZH/BbF4gxyhMkSd9wRki41s3kx+22Of5jDeA64v+rfY3F3iHuA" +
            "s83sXkmt+L05BnimhXxpAu7HH5IXgGlZUxoEx80Ptpm46fOp6n0kfQI3hX8B2DH48zMpuhmAT5u/JulWYDQ+Y9oQN1Vvn7CdwSn6" +
            "rImZTZcrcm8n2aypFgNx/6U9gfck3QRcbmav5xBtJZb1B5kBjAFuwz8ii/APwM7A94g2y4L7Du0L3FH9n5J2w13q43gf+B1wZ9D/" +
            "PPzcN8IH6ZHE+/ucLelO/H7vgX/MlogC/C/+TIVxBp62o9aLPDP2DLpgZpJ0OJ3zXQtf3u8fcegv8Mqq1XIIfxeighw3xM/7zhjR" +
            "vk30h+Oqav80MxsnaVe8cOF5cgvev/EZ0xeBI1B2E/PjamIGLbnn6k5ybfXTSm/tkJbmTU1DKqVZzDlsr6URu0XwoaT/Uch9UbyS" +
            "tysPKmJpKbceJEmOdFeX4/oo3C2/mnGKCU2R56yNyyQnSedGtHFHzLGHxN3LoJ1ESt6I4+NCBY4KOW45+TsQReTgIg9h+XfE8e9K" +
            "qvkxlHSApOsk3SrpJrlFdkDlx6wDzPeSXPRGIDepfkF+g1/JeD5JKWyACWT/pFzrPqtAGR9VjdSZSjfA3KXKQxItf19J98e0NUdV" +
            "ikZJm8v9mqJ4SL6OT3INhyk+1uzNsPaCc40iqQ4j7wATFyoQ6hQoT9sQxTxJoV7k8jCTzLIHbSwzw8uj/Mrtpl0UZrbYzJ40s1HA" +
            "54GD8Olgty87Ymbvm9kpwDbAL/FlQF52AO6VlNVC+DJwZGAJiCTQrZxK9PMwED+/CvsR7dk9GzjGzOYmkJVgWfgDonUln8ETh/VW" +
            "/oRbdMJYAVcRLIM8a1/N2VFAG3BtnAC1VCR9yP4SHhz1o3waPEju3be53P9jhKQDJY2U5744SNKX5A47W8rzpAxWDm9ZM2s1s7+Y" +
            "2f64XuUaio3hiFOUZcLMXjWz0/BqAl/Bb2jUAxPHUOBGeXb6NHQAp5jZB0kPCJTmE2N226rq73F5jm/MEHZwO/B4zD47p2yzxxB8" +
            "DK6K2W2kpFoZK7cnOlzoDjN7LYtcLXhwYdqHEGCEpMuBi3BF4KdxU+9muNVnXdziMgi3DsUNGh34yzsbmC5pKp6G88VgmxyYeBNj" +
            "Zs8A35V0EfB94Ju4sjcPs3IeH0lwjncAd8iXKJsBuwfbFqQrhLcV8EPcfJiUB8zsryn2r/AQLmMYwwDkBcSiKh8IV2Smwsw6JN1G" +
            "9Cxl07Tt9jDG4AaLMEvnp/GP1+gu//8dwlczHUQrkCNpwZNyr5Xx+ONwM+Bc3LKQJzl3HzyYrT9ujt2i6rcO4F1JLwAP48mlnk+Q" +
            "wAeAoLbR8XIX50uA4TnknJbj2FQEX6W/Bds5cjf+XYGv4i/zigma+a7cRJnE2iGyJ9WKm3FUHB5XJjrv81x8iZaFZ2J+zxXm0d0J" +
            "rJPXAz+K2O1oSb+vVISUtA7uLxRG5fnLRB/cXyUPA/BI13pm/q84BI4AzsNP+B+SLpe0lxK605vZC7hZ890cssR54dYNM5tiZmPM" +
            "7MvAtngy6jjXgCEkN8FPxwfvLMTpSyrmzxXpbCbuypwEbYXxIdHXY0Cgb+jNXEX09duOzvqwkUTPii/PU562D74M6WkY7v15HJ56" +
            "4WlJP1eCSF4zmwaMz9ivcB+dzMgTX+VN4YmZvWBmR+BevnEPQNJ0HIOBrB7CcedUefE7iB4EWhK0FXVslNNZLSe7XoWZTSZ6ibkc" +
            "gbdusFyN8kV6nS7+S2npgzvJ9XQ+B4wCnpCHie8T8xInWVrUYiaeFzUPJ+IJjgrBzK4AxsXsljQcpB/J8qPUYs2Y3yuK9lbcKhHG" +
            "YJYup9KyTszvs3pksfj0XEZ0kqwD5D4tu+JOeGFcG1cPKo4W3P13AdHT1qx8hL+UM1hafG0eSy1X/XDz2cr4g7Vq8GdWReyKuBLr" +
            "K8Ajki7G3eiXPFSSNgV2y9j+G7hnaV5OltQGnFlQQbeJuLdsGGkcIr8R6GwmpZQhbpZUWZbOwfVYYYrIFfBpfJbkVVFu7uCJ03s9" +
            "Zva0pHG4O0AtVsENHlEBpjNwD91ctOCBiFNxN/w8vI/HIT0LPI8/IO/i6+I2M4uM2QhmHP3xQWYIbmnYFFf2bkh6RfROwTZB0q/x" +
            "89wCOJPs7v5PF5AmsnL8GcAwSScXEEcU58+U5is0ALhY0pfi7lmFwNq1V8xuk8B9liQ9j1vHwjgiUEQmHnzlgZMHxuz2ZNL2egGX" +
            "AF8ifMl4OtEz+VvMLI+uEoAWM2uT9BTZB5iPcNPYWDObnlWQYJYxJ9jeokpzHdjuN8IHjD3w2IukpvVK2sV28pcvyaoADWMksI28" +
            "wuMtOQavuNlD2jzCewFnkTyq+ltEB24KeKLq3/cBh0XsPxz4OvHVFKs5jeiP0EKy696yLtmayXi8GmmYgj8q9cdC4n1qElH58t0f" +
            "uVc0o83syjyDSxxmNtPMJprZeWa2Bz4TOQZP95DUozjv4FIxGRfNUPxFul/S/vKSuYmRtAvxSdufziDXTySdkaD/7Yj3s3kDn9VW" +
            "GIdbrMIw4NfynMmxSDoa9/eJ4jF8hl2LOGfTKP+ebkkw+/x1xsOrc77kojLAPIS/QFlouBXKzN40s6vNbE+WutjnVb7G8USd+9iN" +
            "wBtVnrd36yjze+DxfCRwM9FT3feI93AN46fyALZlYlgkLS/psEDmuHrmY6uVhcHH6A8xx6wG3CnppDBvZHklxYvxr23cB+SyiBli" +
            "nG/TPpK+FiLDeupmlU6ruJ3wQTWK3xQlQAuAmb0laSKeNT4tB0u6pjrXhDy1wjr413k9fOq6Oq77WImlPjOLqPLexXU2b+FfvCnA" +
            "9Lh1eODbcpqkC/Fp9fG4J3HR/LkghWwcmwfbWcBbkl7GlZMVH49V8LiazXFv6Tj+aGYzcsjzVfwFG4+n0PgI9wjdmc7OkGG0Ab+t" +
            "8f8X4WH9Uc5vg/BUCidIegC3eLbh12BrfLmcJD/PeDzdRBhxCu2+wBhJ++DL5Hn4td8dXz5ty1LdWrfBzOYF3vZpZjLP4iuDYpF0" +
            "WEQkZRyPSDpVnvT3UXnlwvYc7Ume0PsJSVcGsg1TgmJk8jQOxyu6kFZaZqqg2tTynMGNYpo6RzHHRVPPkDSxYBkuqNMzl5RZkqIU" +
            "ypXo7kUZ239JgfOemhhNHdHmqpLeSXE+x6btI6kgg1VstvWiaZUnhv6JpNgsaPL8FpcX1Pf1BV7nRrxUkicOP7RL30kGmB3l5WGK" +
            "4AXVDq6rlunCgvqqxSJJX09wT5aTNCFjHy+qGw8wQbtJP2qhOV+ysmTtGBSQH11k4wXTH7fbn4s71D0kLwVbUxseRAN/Hw+UzMNi" +
            "cgR71eBGPFak3qkkTjezNLl/wZcCr+AJv/PKNx04PEEM1I9xx7CiWQgcZ2Z/jNsxsGD+jG64zCmIa3G/ljiuz7mcXoauyqmrEwrS" +
            "bJbHvRCvxbPuny0P2upEoEnPG2v1IG6BKAQz6zCzC4F9imy3irn4i5W4bEgXVjKzcXh+kETBpDWYChyUxBJhZu1mdiKeNzmX12gV" +
            "U4L+a+l+wuQYh6ekTEt3VfAuwcymEq2DgoQ5X9LS6eKY2dt4/pSexDp4LtOn5Okzlyj9JG2MK+Cy0g78vB7KXTMbjw+Sh+ER4lmT" +
            "R1cQXnlgVzO7MmdbBLOf/Ug/A7wTGG5mcflhuvZ3Ee7/cg/Z44XagCuBHc3s7gzHn4GXbEkzsM5mqbxxlqy8v2cazOQFCeOSj92e" +
            "M59zYmHWCNZiPZW35APNTxWfRjGOW+p+wVlSiGtreXW8CUpXNnWKPB/qrgn6SVzZseqYQZJ+KC9qF5bmcqY87WRUwuo012M3SWOU" +
            "TCe4WK5oPV/+QSmi/88H1/RtuS6rK7PlZVlHqbMS/Ufyd+edkO2UmH5/GXP8yIzns3fIeVRfw9QVIJNQ0yoj6Tiy5wXpLcwBtgly" +
            "yTQU+SxsKB4usQ5u4h+If+EW4GEZb+Kzi5eSJuKSf8mexb2ia9EKbGJmy3j+BsdugIdtDMHjyOYEckwKZr+FIlcQbxJs6+G+MX1x" +
            "58ppePjHC8DLCUpyZOl/MH4P1sJ9jRbhuqUpwDtd/WokLU903FdbSPmWyvGV0j01fyZByE1Iu3fjqU7CeASf+TZGByX/0o1P8PXo" +
            "zZzakIvdQJRhBlPSs5HPxuISrMda2rJSc00XjLIn4OvLjyMP48FiJSU9neOJTgb3GvH1kjITqjQysxdxE+LHjQ+BY82s21ckKCmJ" +
            "Ql5e+Ksxu+XO+RJFpFbazK6itpt3b6UDN/Fmid8oKelufIfoyq2F5HyJIonZ64d4MOTHgbPM7NZmC1FSkhd5PGBcad6bzexf9ZQj" +
            "doAJMtsfSudw+97IFbiXcElJb+BQotOYFpbzJYpEjjtm9m+8WmJPTBCehN8DJzUoWrrZRCn8+hKdNLukByBPb3FizG73m9lz9ZYl" +
            "cQkHM5ssaT9gLL2rgNV1uN4l1D+hF9GB5wcJ+7DMpk6VK0sayib4hyKsMmg7cHEjBEn9tZKnLbiB3lGG8wJg1Mck0zywxGGuL8u6" +
            "4xvQXlrPej7y/NbLh/xsQIeZdZva8ssgz7kyOp8fW1NplXsrl5SUdFfk6QznNnesSM0kJcz1WlJS0mQkbaPis6DVg3ZJV8nNdyUl" +
            "JT0FSSvKI0mnN3UICedpSVGFyUpKSro78gzrv1H3WTZNlnSipDSVDUtKSrozkjaSdKk86XQzeFGuH4oqLlVSUtKTkdetOUFeaWB+" +
            "nQeVD+Q1fA5QOWMpKekWNMRrU15uZGO8AuHueE2fNclXbXEenvv1cbxS4PgiaumWlJQUR1PcwuWWnI2ALfEi6JWsYavi1QMqTkLC" +
            "s5e14lncpgIvA8/hmdleq2eoeUlJST7+Hzh//ZQuDzGAAAAAAElFTkSuQmCC", Base64.DEFAULT);
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
    }
}
