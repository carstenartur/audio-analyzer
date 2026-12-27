package benchmark;
import de.regelsuche.math.algorithms.scientific.EquationModel;
import de.regelsuche.math.algorithms.scientific.SparseEquationSearch;

import java.io.*;
import java.util.Arrays;

/** Partitioned fit and selection. The last rows never enter the objective. */
public final class Rules {
    static double value(EquationModel m,double[] r){
        double p=m==null?0:m.predict(r);
        return Double.isFinite(p)?Math.clamp(p,-6,6):0;
    }
    static double loss(EquationModel m,double[][] x,double[] y,int a,int end){
        double sum=0;
        for(int i=a;i<end;i++){
            double e=y[i]-value(m,x[i]);
            sum+=e*e;
        }
        return sum/(end-a);
    }
    public static void main(String[] args)throws Exception{
        var in=new DataInputStream(new BufferedInputStream(System.in));
        var out=new DataOutputStream(new BufferedOutputStream(System.out));
        try(var log=new PrintWriter(args[0],java.nio.charset.StandardCharsets.UTF_8)){
            int count=in.readInt();
            for(int j=0;j<count;j++){
                int n=in.readInt(),d=in.readInt(),fit=in.readInt(),end=in.readInt();
                double[][] x=new double[n][d];double[] y=new double[n];
                for(int i=0;i<n;i++){
                    for(int k=0;k<d;k++)x[i][k]=in.readDouble();
                    y[i]=in.readDouble();
                }
                var models=SparseEquationSearch.fit(Arrays.copyOf(x,fit),Arrays.copyOf(y,fit));
                EquationModel chosen=null;
                double best=loss(null,x,y,fit,end);
                for(var m:models){
                    double cost=loss(m,x,y,fit,end)+.001*m.complexity();
                    if(cost<best){best=cost;chosen=m;}
                }
                log.println(j+"\t"+models.size()+"\t"+best+"\t"+(chosen==null?"0":chosen.expression()));
                for(double[] row:x)out.writeDouble(value(chosen,row));
            }
        }
        out.flush();
    }
}
